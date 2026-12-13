(ns fukan.cozo.db-test
  "Smoke test for the Cozo engine seam: the native lib loads, a CozoScript query
   runs in-process, and a graph-algorithm fixed rule is available (the migration
   relies on `ConnectedComponents`/`SCC`/`DegreeCentrality`)."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.cozo.db :as cozo]))

(deftest engine-runs-a-constant-query
  (testing "a trivial CozoScript query returns its rows"
    (cozo/with-db
      (fn [db]
        (is (= [[1 2] [3 4]] (cozo/q db "?[a, b] <- [[1, 2], [3, 4]]")))))))

(deftest graph-algo-fixed-rules-are-available
  (testing "the build is compiled with the graph-algo feature (ConnectedComponents)"
    (cozo/with-db
      (fn [db]
        ;; two disjoint edges → two components; assert the partition, not the ids
        (let [rows  (cozo/q db "edges[a, b] <- [[1,2],[3,4]]
                                ?[n, c] <~ ConnectedComponents(edges[a, b])")
              comps (->> rows (group-by second) vals (map #(set (map first %))) set)]
          (is (= #{#{1 2} #{3 4}} comps)))))))

(deftest a-failed-query-throws
  (testing "q surfaces a query error rather than returning a bad result"
    (cozo/with-db
      (fn [db]
        (is (thrown? clojure.lang.ExceptionInfo
                     (cozo/q db "?[x] <- [[ this is not valid cozoscript")))))))

;; ── what a run cost ──────────────────────────────────────────────────────────

(deftest with-stats-counts-every-query-and-the-rows-it-answered
  (testing "rows are the figure that does not move with the machine, so they are counted exactly"
    (cozo/with-db
      (fn [db]
        (let [{:keys [value stats]}
              (cozo/with-stats #(do (cozo/q db "?[a] <- [[1], [2], [3]]")
                                    (cozo/q db "?[a] <- [[1]]")
                                    :done))]
          (is (= :done value))
          (is (= 2 (get-in stats [:queries :count])))
          (is (= 4 (get-in stats [:queries :rows])))
          (is (empty? (:slow stats)) "a fast query is summed, not kept by itself"))))))

(deftest a-query-that-throws-is-counted-as-failed
  (testing "a run that failed is the one whose cost a reader needs, so a throw still counts"
    (cozo/with-db
      (fn [db]
        (let [{:keys [stats]}
              (cozo/with-stats #(try (cozo/q db "?[x] <- [[ not cozoscript") (catch Exception _ :threw)))]
          (is (= 1 (get-in stats [:queries :count])))
          (is (= 1 (get-in stats [:queries :failed]))))))))

(deftest phases-sum-and-collecting-is-opt-in
  (testing "a phase timed twice sums; outside `with-stats` nothing is collected and `timed` and
            `record!` only answer"
    (let [{:keys [stats]} (cozo/with-stats #(do (cozo/timed :a (constantly 1))
                                                (cozo/timed :a (constantly 2))
                                                (cozo/record! [:note] (constantly :kept))))]
      (is (contains? (:phases stats) :a))
      (is (= :kept (:note stats))))
    (is (not (cozo/stats?)))
    (is (= 3 (cozo/timed :a (constantly 3))))
    (is (nil? (cozo/record! [:note] (constantly :lost))))))

(deftest a-query-is-counted-under-the-innermost-phase-it-ran-in
  (testing "where a run's queries went, phase by phase: an inner phase claims its own"
    (cozo/with-db
      (fn [db]
        (let [{:keys [stats]}
              (cozo/with-stats #(cozo/timed :outer
                                  (fn []
                                    (cozo/q db "?[a] <- [[1]]")
                                    (cozo/timed :inner (fn [] (cozo/q db "?[a] <- [[1]]") (cozo/q db "?[a] <- [[2]]"))))))]
          (is (= 1 (get-in stats [:by-phase :outer :count])))
          (is (= 2 (get-in stats [:by-phase :inner :count])))
          (is (= 3 (get-in stats [:queries :count]))))))))

(deftest clocked-adds-a-wall-clock-at-a-path
  (let [{:keys [value stats]} (cozo/with-stats #(do (cozo/clocked [:queries :compile-ms] (constantly 1))
                                                    (cozo/clocked [:queries :compile-ms] (constantly 2))))]
    (is (= 2 value))
    (is (number? (get-in stats [:queries :compile-ms]))))
  (is (= 3 (cozo/clocked [:x] (constantly 3))) "outside with-stats it only answers"))

;; ── snapshots ─────────────────────────────────────────────────────────────────

(deftest a-write-names-a-new-snapshot-of-that-db-alone
  (cozo/with-db
    (fn [a]
      (cozo/with-db
        (fn [b]
          (let [a0 (cozo/snapshot-id a) b0 (cozo/snapshot-id b)]
            (is (= a0 (cozo/snapshot-id a)) "asking again names the same snapshot")
            (is (not= a0 b0) "two dbs are two snapshots")
            (cozo/wrote! a)
            (is (not= a0 (cozo/snapshot-id a)) "a write ends the snapshot")
            (is (= b0 (cozo/snapshot-id b)) "and leaves every other db's alone")))))))

(deftest a-write-is-refused-while-relations-are-held
  (cozo/with-db
    (fn [db]
      (cozo/holding! db 1)
      (is (thrown-with-msg? clojure.lang.ExceptionInfo #"held" (cozo/wrote! db))
          "derived rows answer for the snapshot a write would end")
      (cozo/holding! db -1)
      (is (nil? (cozo/wrote! db)) "released, the write goes through"))))

;; ── the cache registry ─────────────────────────────────────────────────────────

(deftest a-cache-keeps-its-bound-and-counts-what-it-served
  (let [nm (cozo/cache! ::probe {:scope :operation :key "a number" :bound 2 :doc "test"})
        n  (atom 0)
        get! #(cozo/cached nm % (fn [] (swap! n inc) (* 10 %)))
        {:keys [stats]} (cozo/with-stats #(do (get! 1) (get! 1) (get! 2) (get! 3) (get! 1)))]
    (is (= 4 @n) "1 once, 2, 3, then 1 again: past the bound of 2 it was dropped")
    (is (= {:hits 1 :misses 4} (get-in stats [:caches ::probe])))
    (is (= 2 (:size (some #(when (= ::probe (:name %)) %) (cozo/caches)))))
    (is (= nil (cozo/cached nm :nil-valued (constantly nil))))
    (is (= nil (cozo/cached nm :nil-valued #(throw (ex-info "derived twice" {}))))
        "a nil value is kept like any other")))

(deftest a-cache-must-say-its-scope-and-bound
  (is (thrown? clojure.lang.ExceptionInfo (cozo/cache! ::bad {:scope :forever :bound 1})))
  (is (thrown? clojure.lang.ExceptionInfo (cozo/cache! ::bad {:scope :snapshot}))))

;; ── plans ──────────────────────────────────────────────────────────────────────

(deftest a-join-with-no-key-bound-is-a-scan-and-a-bound-prefix-is-not
  (cozo/with-db
    (fn [db]
      (cozo/q db ":create t {a: Int, b: Int}")
      (cozo/q db ":create u {c: Int}")
      (is (= [] (cozo/scans (cozo/explain db "?[b] := *u[c], *t[c, b]")))
          "the key's first column is bound: a seek")
      (is (= ["t"] (cozo/scans (cozo/explain db "?[a] := *u[c], *t[a, c]")))
          "only its second is: the whole relation is read and joined")
      (let [{:keys [stats]} (cozo/with-stats #(cozo/explain db "?[a] := *t[a, 1]"))]
        (is (nil? (:queries stats)) "planning is no query")))))
