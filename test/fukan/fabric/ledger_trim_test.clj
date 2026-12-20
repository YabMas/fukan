(ns fukan.fabric.ledger-trim-test
  "Loading a large ledger with its STALE evidence cut down to the entry that shows it stale
   (`ledger/trimmed`, `liveness/with-ledger`): the calculus answers exactly what it answers over the
   whole ledger, and where what decided a cut is not so in the model the ledger is loaded into, the
   whole ledger is loaded instead."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.cozo.build :as build]
            [fukan.fabric.carry-model]
            [fukan.fabric.ledger :as ledger]
            [fukan.fabric.liveness :as liveness]
            [fukan.fabric.support :as f]))

(def ^:private nss '[fukan.fabric.carry-model])

(defn- i [sym] (f/id (ns-resolve 'fukan.fabric.carry-model sym)))

(defn- reworded
  "Call `thunk` with the claim var `sym` reworded to `text`, restoring it after."
  [sym text thunk]
  (let [v   (ns-resolve 'fukan.fabric.carry-model sym)
        old @v]
    (try (alter-var-root v assoc :doc text) (thunk)
         (finally (alter-var-root v (constantly old))))))

(defn- ledger
  "Evidence over the carry model whose traces read more than their subject, so a cut is a cut."
  [db]
  (let [at #(vector (i %) (f/digest db (i %)))
        ev #(f/evidence db %1 (i %2) :holds 10 :trace %3)]
    [(ev "e-goal" 'goal-met [(at 'aside-holds)])
     (ev "e-part" 'part-holds [(at 'goal-met) (at 'aside-holds)])
     (ev "e-aside" 'aside-holds [(at 'goal-met) (at 'part-holds)])
     (ev "e-j" 'j-whole [(at 'whole-holds)])
     {:id "a-assumes" :of (i 'part-assumes) :read (f/digest db (i 'part-assumes)) :by "test" :at (f/at 10)}]))

(defn- digests [db] (into {} (for [s '[goal-met part-holds whole-holds aside-holds part-assumes j-whole]]
                               [(i s) #{(f/digest db (i s))}])))

(defn- answers
  [db]
  (into {} (for [rel [:valid :live :due :rootcause :waiting :accepted]] [rel (f/names db rel)])))

(defn- model [records] (build/model->cozo nss {:planes {ledger/plane records}}))

(deftest stale-evidence-is-cut-to-what-shows-it-stale
  (let [records (ledger (f/build nss []))]
    (reworded 'part-holds "The part keeps every record it is given."
      (fn []
        (let [{kept :records relied :relied} (ledger/trimmed records (digests (f/build nss [])))
              by-id (into {} (map (juxt :id identity)) kept)]
          (testing "evidence tracing the reworded claim keeps only that entry"
            (is (= [(i 'part-holds)] (map first (:trace (by-id "e-part")))))
            (is (= [(i 'part-holds)] (map first (:trace (by-id "e-aside"))))))
          (testing "evidence nothing moved under is as it was, and so is every other record"
            (is (= (filter #(#{"e-goal" "e-j" "a-assumes"} (:id %)) records)
                   (filter #(#{"e-goal" "e-j" "a-assumes"} (:id %)) kept))))
          (testing "what decided the cuts is the reworded claim at the digest the judges read"
            (is (= [[(i 'part-holds) (second (first (:trace (by-id "e-part"))))]] relied))))))))

(deftest evidence-another-record-names-is-kept-whole
  (let [records (ledger (f/build nss []))
        naming  {:id "a-e-part" :of "e-part" :read "whatever" :by "test" :at (f/at 11)}]
    (reworded 'part-holds "The part keeps every record it is given."
      (fn []
        (let [kept (:records (ledger/trimmed (conj records naming) (digests (f/build nss []))))]
          (is (= 3 (count (:trace (first (filter #(= "e-part" (:id %)) kept)))))))))))

(deftest the-calculus-answers-the-same-over-a-trimmed-ledger
  (let [records (ledger (f/build nss []))]
    (reworded 'part-holds "The part keeps every record it is given."
      (fn []
        (with-redefs [liveness/trim-from 0]
          (let [whole (f/build nss records)
                cut   (#'liveness/with-ledger model records)]
            (testing "the trimmed ledger is the one loaded: a cut record's own digest moved"
              (is (not= (f/digest whole "e-part") (f/digest cut "e-part"))))
            (is (= (answers whole) (answers cut)))))))))

(deftest an-obligation-entry-is-kept-whole-and-decided-by-its-half
  (let [ob     (str "l" ledger/obligation-separator "c")
        record {:id "e-ob" :subject "s" :aspect :truth :verdict :holds :by "test" :at (f/at 1)
                :trace [["s" "ds"] [ob (str "dl" ledger/obligation-separator "dc")] ["x" "dx"]]}
        {[kept] :records relied :relied} (ledger/trimmed [record] {"s" #{"ds"} "l" #{"dl"} "c" #{"moved"} "x" #{"dx"}})]
    (is (= [[ob (str "dl" ledger/obligation-separator "dc")]] (:trace kept)))
    (is (= [["c" "dc"]] relied))))

(deftest a-cut-the-loaded-model-contradicts-loads-the-whole-ledger
  (testing "what decided a cut, read off the model without the ledger, is current in the model with
            it, where another entry has moved: the trimmed model, which would hold the evidence
            valid, is not kept, and the evidence is stale as the whole ledger says"
    (let [records (ledger (f/build nss []))
          skewed  (fn [roots]
                    (if (seq roots)
                      (reworded 'goal-met "The goal is met, mostly." #(model roots))
                      (reworded 'part-holds "The part keeps every record it is given." #(model roots))))]
      (with-redefs [liveness/trim-from 0]
        (let [db (#'liveness/with-ledger skewed records)]
          (is (not (contains? (f/names db :valid) "e-part")))
          (is (= (reworded 'goal-met "The goal is met, mostly." #(answers (f/build nss records)))
                 (answers db))))))))
