(ns fukan.fabric.cites-test
  "A docstring carries no weight (doc/STACK.md §9 step 4, §10), on
   `fukan.fabric.reference-model.cites`: the law refuses an element's docstring citing a claim in
   brackets, and never a statement's, whose citation the liveness reading lists instead."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.cozo.law :as law]
            [fukan.cozo.query :as cq]
            [fukan.fabric.liveness :as liveness]
            [fukan.fabric.support :as f]
            [fukan.fabric.reference-model.cites]))

(def ^:private at "fukan.fabric.reference-model.cites/")

(defonce ^:private model (delay (f/build '[fukan.fabric.reference-model.cites] [])))

(deftest an-elements-docstring-cites-no-claim
  (let [rows (filter #(= :fabric/docstring-cites (:key %)) (law/check @model))]
    (is (= #{"cites-a-claim" "cites-the-gone"}
           (set (for [r rows [n] (:offenders r)] (:entity/name (cq/entity @model n)))))
        "a citation of a claim since deleted is one too; a malli form, a datalog clause, one letter,
         a capital and a phrase are none, and neither is any statement's")))

(deftest a-claim-citing-another-is-a-reading
  (is (= [{:claim (str at "answers-in-order") :cites [(str at "answers-once")]}]
         (get-in (liveness/report @model {}) [:flags :cited-premises]))
      "only what names a statement is a premise, and an argument's citation is not a claim's"))
