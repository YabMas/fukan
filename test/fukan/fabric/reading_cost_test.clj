(ns fukan.fabric.reading-cost-test
  "What a liveness reading COSTS, counted — queries, not milliseconds, so the test means the same on
   any machine at any load. A reading's queries are a fixed program over the model: how many it asks
   must not grow with what the model holds. Each test here pins one way that broke."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is use-fixtures]]
            [fukan.cozo.db :as db]
            [fukan.model.extraction :as extraction]
            [fukan.fabric.liveness :as liveness]
            [fukan.fabric.model :as model]
            [fukan.infra.model]))

;; The code plane is read by the composition's extractor; install it for the run, as
;; facts-design-test does, and put back what was there.
(use-fixtures :once
  (fn [t]
    (let [was @@#'extraction/fact-extractor]
      (extraction/register-fact-extractor! @#'fukan.infra.model/extract-project-facts)
      (try (t) (finally (extraction/register-fact-extractor! was))))))

(defn- reading
  "A code reading of `n` claims on a namespace whose public function calls a chain of `k` private
   ones — each claim's footprint is `k` + 2 nodes: the element, `runs` and the chain — and of `j`
   arguments for an obligation the element owes a goal above it, each from its own premise. Answers
   `{:footprint n :rows n :arguments n :queries n}`."
  ([n k] (reading n k 1))
  ([n k j]
  (let [dir  (doto (io/file (System/getProperty "java.io.tmpdir") (str "fabric-cost-" (System/nanoTime))) .mkdirs)
        file (io/file dir "src" "shop" "store.clj")
        _    (io/make-parents file)
        _    (spit file (str "(ns shop.store)\n"
                             (str/join (for [i (range k)]
                                         (str "(defn- step" i " [x] "
                                              (if (= i (dec k)) "x" (str "(step" (inc i) " x)")) ")\n")))
                             "(defn runs [db] (step0 db))\n"))
        dsg  (doto (io/file dir "design.edn")
               (spit (pr-str (vec (concat [{:sort :fukan.common.vocab.grouping/Grouping :id "store-runs" :doc "runs."}
                                    {:sort :fukan.fabric.realizes/Realizes :id "x-runs"
                                     :slots {:lower "shop.store/runs" :upper "store-runs"}}]
                                   (for [i (range n)]
                                     {:sort :fukan.fabric.claim/Claim :id (str "runs-" i)
                                      :doc "runs answers every run."
                                      :slots {:owner "store-runs" :reads ["store-runs"] :kind "guarantee"
                                              :source "judged"}})
                                   [{:sort :fukan.common.vocab.grouping/Grouping :id "goal" :doc "the goal."}
                                    {:sort :fukan.fabric.claim/Claim :id "goal-met" :doc "Every run is answered."
                                     :slots {:owner "goal" :reads ["goal"] :kind "guarantee" :source "judged"}}
                                    {:sort :fukan.fabric.realizes/Realizes :id "runs-goal"
                                     :slots {:lower "store-runs" :upper "goal" :formal true}}
                                    {:sort :fukan.fabric.realizes/Obligation :id "ob"
                                     :slots {:link "runs-goal" :claim "goal-met"}}]
                                   (for [i (range j)]
                                     {:sort :fukan.fabric.justification/Justification :id (str "why-" i)
                                      :doc "Answering every run meets the goal."
                                      :slots {:owner "store-runs" :target "ob" :premises [(str "runs-" (mod i n))]
                                              :form "fulfilment"}}))))))
        ldg  (doto (io/file dir "ledger.edn") (spit ""))
        cdb  (model/build {:spec-dirs ["no-canvas-here"] :src (str (io/file dir "src"))
                              :ledger [(str ldg)] :facts {"design" [(str dsg)]}})
        {:keys [value stats]} (db/with-stats #(liveness/report cdb {:code? true}))]
    {:footprint (count (:footprint (some #(when (= "runs-0" (:node %)) %) (:nodes value))))
     :rows      (count (filter #(= :claim (:kind %)) (:nodes value)))
     :arguments (count (filter #(and (= :justification (:kind %)) (= "runs-goal⊗goal-met" (:target %)))
                               (:nodes value)))
     :queries   (get-in stats [:queries :count])})))

(deftest a-readings-queries-do-not-grow-with-a-footprint
  ;; 2026-12-12: each footprint node, and each piece of code a realization names, was resolved to
  ;; its id and digest by `cq/entity`, three queries a node — 31,053 of the 31,175 queries a
  ;; reading of nido's own design asked
  (let [small (reading 1 2)
        large (reading 1 40)]
    (is (= [4 42] [(:footprint small) (:footprint large)]) "the footprints differ by the chain")
    (is (= (:queries small) (:queries large))
        "and the reading asks exactly as many queries of either")))

(deftest a-readings-queries-do-not-grow-with-its-claims
  ;; 2026-12-12: each claim row read its claim by `cq/entity`, three queries a claim — 4,113 of the
  ;; queries left in a reading of nido's own design, whose canvas holds 1,371 claims
  (let [few  (reading 1 2)
        many (reading 30 2)]
    (is (= [2 31] [(:rows few) (:rows many)]) "the readings differ by their claims")
    (is (= (:queries few) (:queries many))
        "and ask exactly as many queries of either")))

(deftest a-readings-queries-do-not-grow-with-its-arguments
  ;; 2026-12-13: each argument's target was resolved by a query of its own, and every link, unit
  ;; and premise the reading names by `cq/entity`, three queries each
  (let [few  (reading 1 2 1)
        many (reading 1 2 30)]
    (is (= [1 30] [(:arguments few) (:arguments many)]) "the readings differ by their arguments")
    (is (= (:queries few) (:queries many))
        "and ask exactly as many queries of either")))
