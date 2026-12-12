(ns fukan.fabric.lowest-owner-test
  "L-low on `fukan.fabric.reference-model.lowest`: a claim whose reads all lie at or below one
   element strictly inside its owner is named with the lowest such element; a claim that reads its
   whole, or spans two parts, or reads behind a declared boundary, is not."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.canvas.core.structure :as s]
            [fukan.cozo.law :as law]
            [fukan.cozo.query :as cq]
            [fukan.fabric.support :as f]
            [fukan.fabric.reference-model.lowest]))

(def ^:private nss '[fukan.fabric.reference-model.lowest])

(defonce ^:private model (delay (f/build nss [])))

(defn- db [] @model)

(defn- violations []
  (set (for [v (law/check (db))
             row (:offenders v)]
         [(:key v) (mapv #(:entity/name (cq/entity (db) %)) row)])))

(defn- lower-owners []
  (set (cq/q '[:find ?cn ?en :in $ % :where (fabric-lower-owner ?c ?e) [?c :entity/name ?cn] [?e :entity/name ?en]]
             (db) (s/vocab-rules))))

(deftest a-claim-about-one-part-belongs-on-the-part
  (testing "reads one operation alone: the operation"
    (is (contains? (lower-owners) ["isolated" "op"])))
  (testing "reads one step alone: the step, the lowest — not the operation above it"
    (is (contains? (lower-owners) ["deep" "op-step"]))
    (is (not (contains? (lower-owners) ["deep" "op"]))))
  (testing "reads an operation and its own step: the operation, which holds both"
    (is (contains? (lower-owners) ["nested" "op"])))
  (testing "an operation's own claim about its step: the step"
    (is (contains? (lower-owners) ["op-own-step" "op-step"]))))

(deftest a-claim-about-a-relation-stays
  (testing "reads the whole as well as the part"
    (is (not-any? #(= "relational" (first %)) (lower-owners))))
  (testing "spans two parts"
    (is (not-any? #(= "spans" (first %)) (lower-owners))))
  (testing "reads only its owner"
    (is (not-any? #(= "on-op" (first %)) (lower-owners))))
  (testing "reads behind a declared boundary: no part of the owner's interior — L9's to refuse"
    (is (not-any? #(= "sealed-reads-inner" (first %)) (lower-owners)))))

(deftest a-claim-read-from-perspectives
  (testing "from a perspective where the operation is part of the tool: the operation"
    (is (contains? (lower-owners) ["seen-inside" "op"])))
  (testing "from a perspective where the operation stands alone: no part of the owner — L9's to refuse"
    (is (not-any? #(= "seen-alone" (first %)) (lower-owners))))
  (testing "from both: it holds only if it holds from each, and from the view the operation is no part of the tool"
    (is (not-any? #(= "seen-both" (first %)) (lower-owners)))))

(deftest the-law-names-each-claim-once-with-its-lowest-owner
  (is (= #{[:fabric/lower-owner ["isolated" "op"]]
           [:fabric/lower-owner ["seen-inside" "op"]]
           [:fabric/footprint ["seen-alone" "op"]]
           [:fabric/footprint ["seen-both" "op"]]
           [:fabric/lower-owner ["deep" "op-step"]]
           [:fabric/lower-owner ["nested" "op"]]
           [:fabric/lower-owner ["op-own-step" "op-step"]]
           [:fabric/footprint ["sealed-reads-inner" "inner"]]}
         (violations))))
