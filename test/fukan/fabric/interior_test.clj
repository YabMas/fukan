(ns fukan.fabric.interior-test
  "Interiors and levels on `fukan.fabric.reference-model.interior`: owning a claim does not take an
   element out of its container's interior — only a declared boundary does — and a part no level
   lists is at the level of the member containing it."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.canvas.core.structure :as s]
            [fukan.cozo.law :as law]
            [fukan.cozo.query :as cq]
            [fukan.fabric.support :as f]
            [fukan.fabric.reference-model.interior]))

(def ^:private nss '[fukan.fabric.reference-model.interior])

(defonce ^:private model (delay (f/build nss [])))

(defn- db [] @model)

(defn- named-pairs
  "`#{[a b]}` — the entity names of every row of the binary relation `rel`."
  [rel]
  (set (cq/q (vec (concat '[:find ?an ?bn :in $ % :where]
                          [(list rel '?a '?b) '[?a :entity/name ?an] '[?b :entity/name ?bn]]))
             (db) (s/vocab-rules))))

(defn- violations []
  (set (for [v (law/check (db))
             row (:offenders v)]
         [(:key v) (mapv #(:entity/name (cq/entity (db) %)) row)])))

(deftest an-owner-stays-inside-its-container
  (testing "op owns a claim — it is a unit — and is still in tool's interior, with its step"
    (is (contains? (f/names (db) :unit) "op"))
    (is (contains? (named-pairs 'fabric-inside) ["op" "tool"]))
    (is (contains? (named-pairs 'fabric-inside) ["op-step" "tool"])))
  (testing "so tool's claims reading op and op's step answer L9"
    (is (not-any? #(and (= :fabric/footprint (first %)) (#{"tool-uses-op" "tool-steps"} (first (second %))))
                  (violations)))))

(deftest a-declared-boundary-stops-the-interior
  (testing "inner owns a claim and a vocabulary declares it a boundary: it is not in sealed's interior"
    (is (not (contains? (named-pairs 'fabric-inside) ["inner" "sealed"])))
    (is (contains? (violations) [:fabric/footprint ["sealed-reads-inner" "inner"]])))
  (testing "a boundary is still its own interior: its own claim answers L9"
    (is (not (contains? (violations) [:fabric/footprint ["inner-holds" "inner"]])))))

(deftest a-part-no-level-lists-is-at-its-container-s-level
  (let [levels (named-pairs 'fabric-level-of)]
    (testing "listed members keep their level"
      (is (contains? levels ["tool" "shape"]))
      (is (contains? levels ["goal" "purpose"])))
    (testing "parts at any depth take the level of the member containing them"
      (is (contains? levels ["op" "shape"]))
      (is (contains? levels ["op-step" "shape"]))
      (is (contains? levels ["inner" "shape"])))
    (testing "each at one level only"
      (is (= 1 (count (filter #(= "op-step" (first %)) levels)))))
    (testing "an element nothing contains and no level lists has none — its claim's owner is refused"
      (is (not-any? #(= "stray" (first %)) levels))
      (is (contains? (violations) [:fabric/owner-in-no-level ["stray-claim" "stray"]])))))

(deftest only-these-laws-are-broken
  (testing "and the tool's claims about its operation alone belong on the operation (L-low)"
    (is (= #{[:fabric/footprint ["sealed-reads-inner" "inner"]]
             [:fabric/owner-in-no-level ["stray-claim" "stray"]]
             [:fabric/lower-owner ["tool-uses-op" "op"]]
             [:fabric/lower-owner ["tool-steps" "op-step"]]}
           (violations)))))
