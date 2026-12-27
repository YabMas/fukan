(ns fukan.fabric.held-role-test
  "A design held as facts — no canvas, so read with the fabric loaded and nothing else — may
   declare roles and select by them: the fabric loads `Role`, and a reading of such a design accepts
   a `Role` fact and makes the instances a generic selects through it."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [fukan.fabric.liveness :as liveness]
            [fukan.fabric.model :as model]
            [fukan.model.extraction :as extraction]
            [fukan.infra.model]))

;; The code plane is read by the composition's extractor, installed for this run and put back after,
;; as `fukan.fabric.facts-design-test` does.
(use-fixtures :once
  (fn [t]
    (let [was @@#'extraction/fact-extractor]
      (extraction/register-fact-extractor! @#'fukan.infra.model/extract-project-facts)
      (try (t) (finally (extraction/register-fact-extractor! was))))))

(defn- requires
  "The namespaces the `ns` form of `resource` requires."
  [resource]
  (let [[_ _ & clauses] (with-open [r (java.io.PushbackReader. (io/reader (io/resource resource)))]
                          (edn/read r))]
    (set (for [c clauses :when (and (seq? c) (= :require (first c))) spec (rest c)]
           (if (vector? spec) (first spec) spec)))))

(defn- facts-file [nodes]
  (doto (io/file (System/getProperty "java.io.tmpdir") (str "held-role-" (System/nanoTime) ".edn"))
    (spit (pr-str nodes))))

(def ^:private held
  [{:sort :fukan.fabric.level/Level :id "lv-intent" :slots {:member ["goal"]}}
   {:sort :fukan.fabric.level/Level :id "lv-design" :slots {:above "lv-intent" :member ["holder" "svc"]}}
   {:sort :fukan.fabric.level/Level :id "lv-impl" :slots {:above "lv-design" :produced-on "code"}}
   {:sort :fukan.common.vocab.grouping/Grouping :id "goal"}
   {:sort :fukan.common.vocab.grouping/Grouping :id "holder"}
   {:sort :fukan.common.vocab.grouping/Grouping :id "x"}
   {:sort :fukan.common.vocab.grouping/Grouping :id "svc" :slots {:child ["x"]}}
   {:sort :fukan.common.vocab.role/Role :id "handlers" :slots {:plays ["x"]}}
   {:sort :fukan.fabric.realizes/Realizes :id "serves" :slots {:lower "holder" :upper "goal"}}
   {:sort :fukan.fabric.generic/Generic :id "logs" :doc "Every handler logs."
    :slots {:owner "holder" :kind "guarantee" :source "judged"
            :select '[(plays ?r ?n) [?r :entity/id "handlers"]]}}])

(deftest the-fabric-loads-role
  (testing "requiring the fabric is what registers Role — no canvas, no other vocabulary needed"
    (is (contains? (requires "fukan/fabric.clj") 'fukan.common.vocab.role))))

(deftest a-held-design-reading-accepts-a-role-fact
  (let [ledger (doto (io/file (System/getProperty "java.io.tmpdir") (str "held-role-ledger-" (System/nanoTime) ".edn")) (spit ""))
        db     (model/build {:spec-dirs ["no-such-spec-dir"] :ledger [(str ledger)]
                                :facts {"design" [(str (facts-file held))]}})
        r      (liveness/report db {:code? false})]
    (testing "the role fact is read, and the generic selecting through it makes its instance"
      (is (= [{:generic "logs" :holder "holder" :instances 1}]
             (mapv #(select-keys % [:generic :holder :instances]) (:generics r))))
      (is (some #(= "logs@x" (:node %)) (:nodes r))))))

(deftest a-held-design-realized-in-code-makes-its-instances
  (testing "an element realized in code is read by the design-only build as a mention of what it
            does not hold, so the pass runs and the full model links the realization"
    (let [src    (doto (io/file (System/getProperty "java.io.tmpdir") (str "held-role-src-" (System/nanoTime) "/sim"))
                   (.mkdirs))
          _      (spit (io/file src "board.clj") "(ns sim.board \"The board.\")\n(defn render \"Every run.\" [runs] runs)\n")
          nodes  (conj held {:sort :fukan.fabric.realizes/Realizes :id "x-in-code" :slots {:lower "sim.board" :upper "x"}})
          ledger (doto (io/file (System/getProperty "java.io.tmpdir") (str "held-role-ledger-" (System/nanoTime) ".edn")) (spit ""))
          db     (model/build {:spec-dirs ["no-such-spec-dir"] :src (str (.getParentFile src)) :ledger [(str ledger)]
                                  :facts {"design" [(str (facts-file nodes))]}})
          r      (liveness/report db {:code? true})
          row    (first (filter #(= "logs@x" (:node %)) (:nodes r)))]
      (is (some? row))
      (is (true? (:realized row)) "its footprint holds the code realizing x"))))

