(ns fukan.fabric.ledger-trim-test
  "Loading a large ledger with its STALE evidence left out — cut down to the entry that shows it
   stale where its subject is gone, since that is an orphan
   (`ledger/trimmed`, `liveness/with-ledger`): the calculus answers exactly what it answers over the
   whole ledger, and where what decided a cut is not so in the model the ledger is loaded into, the
   whole ledger is loaded instead."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.cozo.build :as build]
            [fukan.cozo.db :as db]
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

(deftest stale-evidence-on-a-node-that-stands-is-left-out
  (let [records (ledger (f/build nss []))]
    (reworded 'part-holds "The part keeps every record it is given."
      (fn []
        (let [{kept :records relied :relied} (ledger/trimmed records (digests (f/build nss [])))
              by-id (into {} (map (juxt :id identity)) kept)]
          (testing "evidence tracing the reworded claim is not loaded"
            (is (= #{"e-goal" "e-j" "a-assumes"} (set (keys by-id)))))
          (testing "evidence nothing moved under is as it was, and so is every other record"
            (is (= (filter #(#{"e-goal" "e-j" "a-assumes"} (:id %)) records)
                   (filter #(#{"e-goal" "e-j" "a-assumes"} (:id %)) kept))))
          (testing "what decided the cuts is the reworded claim at the digest the judges read"
            (is (= (filter #(= (i 'part-holds) (first %)) (:trace (first (filter #(= "e-part" (:id %)) records)))) relied))))))))

(deftest evidence-another-record-names-is-kept-whole
  (let [records (ledger (f/build nss []))
        naming  {:id "a-e-part" :of "e-part" :read "whatever" :by "test" :at (f/at 11)}]
    (reworded 'part-holds "The part keeps every record it is given."
      (fn []
        (let [kept (:records (ledger/trimmed (conj records naming) (digests (f/build nss []))))]
          (is (= 3 (count (:trace (first (filter #(= "e-part" (:id %)) kept)))))))))))

(deftest evidence-naming-a-node-that-is-gone-is-left-out
  (testing "as over a model of part of the code, which holds none of the rest a judge read"
    (let [db      (f/build nss [])
          whole   (ledger db)
          gone    ["src.gone/away" "dg"]
          reads   {:id "e-reads" :subject (i 'goal-met) :aspect :truth :verdict :holds :by "test" :at (f/at 12)
                   :trace [[(i 'goal-met) (f/digest db (i 'goal-met))] ["e-goal" "whatever"]]}
          records (conj (mapv #(cond-> % (= "e-part" (:id %)) (update :trace conj gone)) whole) reads)
          {kept :records relied :relied} (ledger/trimmed records (digests db))]
      (is (empty? (filter #(= "e-part" (:id %)) kept)))
      (is (= [gone] relied))
      (testing "an entry naming a ledger record is not one naming a node that is gone"
        (is (= (remove #(= "e-part" (:id %)) records) kept)))
      (with-redefs [liveness/trim-from 0]
        (is (= (answers (f/build nss records)) (answers (#'liveness/with-ledger model records))))))))

(deftest a-failure-and-an-objection-read-the-same-where-the-code-they-name-is-not-read
  (testing "a model of part of the code holds no node for the rest: a verdict that read some of it
            is stale before any cut, and an objection has no trace, so a cut hides neither"
    (let [db     (f/build nss [])
          gone   ["src.unread/away" "dg"]
          here   (fn [s] [(i s) (f/digest db (i s))])
          fails  #(f/evidence db %1 (i %2) :fails %3 :trace %4)
          object (fn [id s] {:id id :aim (i s) :against :truth :by "test" :at (f/at 20) :text "It does not."})
          reads  (fn [records]
                   (let [db (#'liveness/with-ledger model records)]
                     (try (into {} (for [rel [:holds :valid :orphan :open :rebutted :broken :met :live :due :rootcause]]
                                     [rel (f/names db rel)]))
                          (finally (db/close db)))))
          held   (ledger db)]
      (doseq [[what more] {"a failure that read unread code, after a holding verdict"
                           [(fails "x-goal" 'goal-met 30 [gone])]
                           "a failure on code read, beside one that read unread code"
                           [(fails "x-goal" 'goal-met 30 [(here 'aside-holds)]) (fails "x-part" 'part-holds 30 [gone])]
                           "an open objection, to a claim whose verdict read unread code"
                           [(fails "x-aside" 'aside-holds 30 [gone]) (object "r-aside" 'aside-holds)]
                           "an objection judged by a verdict that read unread code"
                           [(object "r-goal" 'goal-met)
                            {:id "x-r" :subject "r-goal" :aspect :truth :verdict :fails :by "test" :at (f/at 30)
                             :trace [["r-goal" "whatever"] gone]}]}
              :let [records (into held more)]]
        (testing what
          (let [whole (with-redefs [liveness/trim-from Long/MAX_VALUE] (reads records))]
            (is (= whole (with-redefs [liveness/trim-from 0] (reads records))))
            (is (< (count (:records (ledger/trimmed records (digests db)))) (count records))
                "something was left out")))))))

(deftest the-calculus-answers-the-same-over-a-trimmed-ledger
  (let [records (ledger (f/build nss []))]
    (reworded 'part-holds "The part keeps every record it is given."
      (fn []
        (with-redefs [liveness/trim-from 0]
          (let [whole (f/build nss records)
                cut   (#'liveness/with-ledger model records)]
            (testing "the trimmed ledger is the one loaded: a stale record is not in it"
              (is (some? (f/digest whole "e-part")))
              (is (nil? (f/digest cut "e-part"))))
            (is (= (answers whole) (answers cut)))))))))

(deftest a-stale-record-whose-subject-is-gone-is-still-an-orphan
  (testing "an orphan is the one thing the calculus reads a stale record as, an obligation's too:
            gone with either half of it, and none where both halves stand"
    (let [db      (f/build nss [])
          d       #(f/digest db (i %))
          pair    (fn [a b] (str a ledger/obligation-separator b))
          stale   (fn [id s] {:id id :subject s :aspect :truth :verdict :holds :by "test" :at (f/at 30)
                              :trace [[s "moved"] [(i 'goal-met) (d 'goal-met)] [(i 'part-holds) "moved"]]})
          records (into (ledger db)
                        [(stale "x-gone" "src.gone/away")
                         (stale "x-half" (pair (i 'goal-met) "src.gone/away"))
                         (stale "x-both" (pair (i 'goal-met) (i 'part-holds)))
                         (stale "x-here" (i 'part-holds))
                         {:id "r-goal" :aim (i 'goal-met) :against :truth :by "test" :at (f/at 20) :text "It is not."}
                         (stale "x-finding" "r-goal")])
          orphans (fn [from] (with-redefs [liveness/trim-from from]
                               (let [db (#'liveness/with-ledger model records)]
                                 (try (f/names db :orphan) (finally (db/close db))))))]
      (is (= #{"x-gone" "x-half"} (set (orphans Long/MAX_VALUE)) (set (orphans 0))))
      (is (= #{"x-gone" "x-half"} (into #{} (comp (map :id) (filter #(re-find #"^x-" %)))
                                        (:records (ledger/trimmed records (digests db)))))
          "and only those of the stale ones are loaded"))))

(deftest an-obligation-entry-is-kept-whole-and-decided-by-its-half
  (let [ob     (str "l" ledger/obligation-separator "c")
        record {:id "e-ob" :subject "away" :aspect :truth :verdict :holds :by "test" :at (f/at 1)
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
