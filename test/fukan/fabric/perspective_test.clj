(ns fukan.fabric.perspective-test
  "Perspective-relative interiors on `fukan.fabric.reference-model.perspective`: a part is inside its
   container from one perspective and stands alone from another; a claim, an assumption and a
   composition are each read from their own perspective; a perspective-free boundary holds from
   every one; and a claim's footprint is traced from its perspective."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.canvas.core.structure :as s]
            [fukan.cozo.law :as law]
            [fukan.cozo.query :as cq]
            [fukan.fabric.liveness :as liveness]
            [fukan.fabric.support :as f]
            [fukan.fabric.reference-model.perspective]))

(def ^:private nss '[fukan.fabric.reference-model.perspective])

(defonce ^:private model (delay (f/build nss [])))

(defn- db [] @model)

(defn- named
  "`#{[a b …]}` — the entity names of every row of the relation `rel` of `arity`."
  [rel arity]
  (let [vs (mapv #(symbol (str "?v" %)) (range arity))
        ns (mapv #(symbol (str "?n" %)) (range arity))]
    (set (cq/q (vec (concat [:find] ns '[:in $ % :where]
                            [(apply list rel vs)]
                            (map (fn [v n] [v :entity/name n]) vs ns)))
               (db) (s/vocab-rules)))))

(defn- violations []
  (set (for [v (law/check (db))
             row (:offenders v)]
         [(:key v) (mapv #(:entity/name (cq/entity (db) %)) row)])))

(deftest a-perspective-is-any-element-something-is-read-from
  (is (= #{["audit"] ["daily"]} (named 'fabric-perspective 1))))

(deftest a-part-is-inside-from-one-perspective-and-alone-from-another
  (let [inside (named 'fabric-inside-from 3)]
    (testing "from daily, desk and its drawer are inside team"
      (is (contains? inside ["desk" "team" "daily"]))
      (is (contains? inside ["drawer" "team" "daily"])))
    (testing "from audit, desk stands alone: neither it nor its drawer is inside team"
      (is (not (contains? inside ["desk" "team" "audit"])))
      (is (not (contains? inside ["drawer" "team" "audit"]))))
    (testing "desk's own interior holds its drawer from audit too — a boundary is its own interior"
      (is (contains? inside ["drawer" "desk" "audit"]))
      (is (contains? (named 'fabric-in-interior-from 3) ["desk" "desk" "audit"]))))
  (testing "under no perspective, a boundary declared from audit stops nothing"
    (is (contains? (named 'fabric-inside 2) ["drawer" "team"])))
  (testing "a perspective-free boundary is a boundary from every perspective"
    (is (not-any? #(= ["safe" "vault"] (subvec % 0 2)) (named 'fabric-inside-from 3)))))

(deftest l9-reads-the-interior-from-the-claim-s-perspective
  (let [vs (violations)]
    (testing "the same read is clean from daily and under no perspective, refused from audit"
      (is (contains? vs [:fabric/footprint ["team-drawer-audit" "drawer"]]))
      (is (not-any? #(and (= :fabric/footprint (first %))
                          (#{"team-drawer-daily" "team-drawer-plain"} (first (second %))))
                    vs)))
    (testing "an owner is its own interior from every perspective"
      (is (not-any? #(#{"team-whole-audit" "desk-holds-audit"} (first (second %))) vs)))
    (testing "a perspective-free boundary is honoured from a perspective"
      (is (contains? vs [:fabric/footprint ["vault-safe-daily" "safe"]])))))

(deftest an-assumption-answers-from-its-own-perspective
  (let [vs (violations)]
    (testing "an assumption from audit covers a claim from audit, and itself"
      (is (not-any? #(#{"shop-keeps-book-audit" "shop-relies-book"} (first (second %))) vs)))
    (testing "but not a claim under no perspective"
      (is (contains? vs [:fabric/footprint ["shop-keeps-book" "book"]])))
    (testing "an assumption from no perspective holds from every perspective"
      (is (not-any? #(= "shop-inks-daily" (first (second %))) vs))))
  (testing "the relations themselves"
    (is (contains? (named 'fabric-assumed-about-from 3) ["shop" "book" "audit"]))
    (is (not (contains? (named 'fabric-assumed-about 2) ["shop" "book"])))
    (is (contains? (named 'fabric-assumed-about 2) ["shop" "ink"]))))

(deftest a-composition-reads-its-parts-from-its-perspective
  (testing "drawer is a part of team from daily and under no perspective, not from audit"
    (is (contains? (named 'fabric-unit-part-from 3) ["drawer" "team" "daily"]))
    (is (not (contains? (named 'fabric-unit-part-from 3) ["drawer" "team" "audit"])))
    (is (contains? (named 'fabric-unit-part 2) ["drawer" "team"])))
  (testing "so the audit composition alone is refused"
    (let [vs (violations)]
      (is (contains? vs [:fabric/composition-form ["team-argues-audit"]]))
      (is (not-any? #(#{"team-argues-daily" "team-argues-plain"} (first (second %))) vs)))))

(deftest a-discharge-reads-its-neighbour-s-parts-from-its-perspective
  (testing "the drawer's guarantee discharges the shop's rely on the team from daily and under no
            perspective; from audit the drawer is no part of the team, so that discharge is refused"
    (let [vs (violations)]
      (is (contains? vs [:fabric/discharge-form ["shop-discharges-audit"]]))
      (is (not-any? #(#{"shop-discharges-daily" "shop-discharges-plain"} (first (second %))) vs)))))

(deftest a-footprint-is-traced-from-the-claim-s-perspective
  (let [r   (liveness/report (db) {:code? true})
        row (fn [nm] (first (filter #(= (str "fukan.fabric.reference-model.perspective/" nm) (:node %)) (:nodes r))))
        id  #(str "fukan.fabric.reference-model.perspective/" %)]
    (testing "a claim read from a perspective says which"
      (is (= [(id "audit")] (:perspectives (row "team-whole-audit"))))
      (is (= [(id "audit") (id "daily")] (:perspectives (row "team-whole-both"))))
      (is (not (contains? (row "vault-whole") :perspectives))))
    (testing "what the read contains is traced unless it stands alone from there"
      (is (= [(id "desk") (id "team")] (:footprint (row "team-whole-daily"))))
      (is (= [(id "team")] (:footprint (row "team-whole-audit"))))
      (is (= [(id "desk") (id "team")] (:footprint (row "team-whole-both")))
          "a claim held from several is judged from each, so a part inside from one is traced")
      (is (= [(id "vault")] (:footprint (row "vault-whole")))))))

(deftest a-claim-read-from-several-perspectives-must-hold-from-each
  (let [vs (violations)]
    (testing "the read is inside from daily but not from audit, so it is refused"
      (is (contains? vs [:fabric/footprint ["team-drawer-both" "drawer"]])))
    (testing "and a composition read from both is refused for its audit part"
      (is (contains? vs [:fabric/composition-form ["team-argues-both"]])))
    (testing "an owner is its own interior from each"
      (is (not-any? #(= "team-whole-both" (first (second %))) vs)))))

(deftest containment-alone-makes-an-interior
  (testing "cabinet owns nothing and answers for nothing, and its shelf is inside it"
    (is (not (contains? (f/names (db) :unit) "cabinet")))
    (is (contains? (named 'fabric-inside 2) ["shelf" "cabinet"]))
    (is (contains? (named 'fabric-in-interior 2) ["cabinet" "cabinet"]))
    (is (contains? (named 'fabric-inside-from 3) ["shelf" "cabinet" "daily"]))))

(deftest only-these-laws-are-broken
  (is (= #{[:fabric/footprint ["team-drawer-audit" "drawer"]]
           [:fabric/footprint ["vault-safe-daily" "safe"]]
           [:fabric/footprint ["shop-keeps-book" "book"]]
           [:fabric/footprint ["team-drawer-both" "drawer"]]
           [:fabric/composition-form ["team-argues-audit"]]
           [:fabric/composition-form ["team-argues-both"]]
           [:fabric/discharge-form ["shop-discharges-audit"]]
           ;; inside team from daily and under no perspective, and reading the drawer alone: a
           ;; claim about the drawer, which L-low says belongs on the drawer
           [:fabric/lower-owner ["team-drawer-plain" "drawer"]]
           [:fabric/lower-owner ["team-drawer-daily" "drawer"]]}
         (violations))))
