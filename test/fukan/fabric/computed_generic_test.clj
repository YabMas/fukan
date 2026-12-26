(ns fukan.fabric.computed-generic-test
  "A computed generic, end to end, on `fukan.fabric.reference-model.computed-generic`: the
   instantiation pass makes its instances as it does a judged generic's, and a vocabulary rule over
   `fabric-instance-of` answers each one — so with an EMPTY ledger an instance the rule holds is
   live, one it fails is due for having failed, and one it says nothing of is due and flagged
   `:computed-unanswered`. The reading's `:generics` row says which generics are computed."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.fabric.liveness :as liveness]
            [fukan.fabric.support :as f]
            [fukan.model.pipeline :as pipeline]
            [fukan.fabric.reference-model.computed-generic]))

(def ^:private nss '[fukan.fabric.reference-model.computed-generic])

(defn- i [sym] (f/id (ns-resolve 'fukan.fabric.reference-model.computed-generic sym)))
(defn- inst [g el] (str (i g) "@" (i el)))

(defonce ^:private model
  ;; no ledger at all: nothing here is judged
  (delay (f/build nss [] (pipeline/produced-planes nss {}))))

(defonce ^:private report (delay (liveness/report @model {:code? true})))

(defn- row [g el] (first (filter #(= (inst g el) (:node %)) (:nodes @report))))

(deftest a-rule-answers-each-instance-with-no-judge
  (testing "the pass made one instance of the computed generic per handler, and computed it is"
    (is (every? :computed (map #(row 'parted %) '[a b c])))
    (is (nil? (row 'parted 'd))))
  (testing "the rule holds of a: live"
    (is (= :live (:status (row 'parted 'a)))))
  (testing "the rule fails b: due, because it failed"
    (is (= :due (:status (row 'parted 'b))))
    (is (some #(= :failed (:because %)) (:why (row 'parted 'b)))))
  (testing "the rule says nothing of c: due, unanswered, and flagged"
    (is (= :due (:status (row 'parted 'c))))
    (is (some #(= :unanswered (:because %)) (:why (row 'parted 'c))))
    (is (= [(inst 'parted 'c)] (get-in @report [:flags :computed-unanswered])))))

(deftest a-computed-claim-is-traced-at-the-rule-answering-it
  (let [rules (fn [g el] (set (filter #(.startsWith ^String % "relation:") (:footprint (row g el)))))
        digests (liveness/digests @model)]
    (testing "the rule that answers it, and the relations that rule is stated over, at any depth"
      (is (every? (rules 'parted 'a) ["relation:reference-parted-holds" "relation:fabric-claim-owner"
                                      "relation:contains" "relation:child"]))
      (is (every? (rules 'parted 'b) ["relation:reference-parted-fails" "relation:plays"])))
    (testing "and no rule answering another, nor the head they all feed"
      (is (not-any? (rules 'parted 'a) ["relation:reference-parted-fails" "relation:fabric-computed-holds"]))
      (is (not ((rules 'parted 'b) "relation:reference-parted-holds"))))
    (testing "each has a digest a verdict can be traced at"
      (is (every? digests (rules 'parted 'a))))
    (testing "one no rule answers, and a judged one, rest on none"
      (is (= #{} (rules 'parted 'c)))
      (is (= #{} (rules 'logs 'a))))))

(deftest a-judged-generic-beside-it-waits-for-a-judge
  (testing "the judged generic's instances on the same elements are due, never computed"
    (doseq [el '[a b c]]
      (is (= :due (:status (row 'logs el))))
      (is (not (:computed (row 'logs el))))))
  (testing "and none of them is flagged unanswered: a judge, not a rule, owes them"
    (is (not-any? #(.startsWith ^String % (i 'logs)) (get-in @report [:flags :computed-unanswered])))))

(deftest the-generic-row-says-computed-or-judged
  (let [by-id (into {} (map (juxt :generic identity)) (:generics @report))]
    (is (= "computed" (:source (by-id (i 'parted)))))
    (is (= "judged" (:source (by-id (i 'logs)))))
    (is (= 3 (:instances (by-id (i 'parted)))))))
