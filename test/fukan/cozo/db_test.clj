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
