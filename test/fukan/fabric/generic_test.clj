(ns fukan.fabric.generic-test
  "Generic claims and the instantiation pass, on `fukan.fabric.reference-model.generic`: the pass
   makes one instance per generic and element its selection chooses — the generic's text, owned by
   the element — and nothing else; an instance is wanted while its generic's holder is, reads as any
   claim, takes its generic's form, and goes stale when its generic is reworded. The laws refuse an
   instance written by hand (`fukan.fabric.reference-model.generic-hand`) and a generic with no
   selection; a selection reaching into what the fabric derives is refused outright. A role names
   its players without moving them."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.canvas.core.structure :as s]
            [fukan.cozo.law :as law]
            [fukan.cozo.query :as cq]
            [fukan.fabric.instantiation :as instantiation]
            [fukan.fabric.facts :as facts]
            [fukan.fabric.liveness :as liveness]
            [fukan.fabric.support :as f]
            [fukan.model.pipeline :as pipeline]
            [fukan.fabric.reference-model.generic]
            [fukan.fabric.reference-model.generic-bare]
            [fukan.fabric.reference-model.generic-hand]))

(defn- built
  "The model of `nss`, `records` on the ledger and `planes`, with what the design producers derive."
  ([nss records] (built nss records {}))
  ([nss records planes]
   (f/build nss records (merge planes (pipeline/produced-planes nss planes)))))

(def ^:private nss '[fukan.fabric.reference-model.generic])

(defn- i [sym] (f/id (ns-resolve 'fukan.fabric.reference-model.generic sym)))
(defn- inst [g el] (str (i g) "@" (i el)))

(defonce ^:private model
  (delay
    (let [db0 (built nss [])]
      (built nss [(f/evidence db0 "e-logs-a" (inst 'logs 'a) :holds 10)
                  (f/evidence db0 "f-terse" (i 'terse) :holds 10 :aspect :form)
                  (f/evidence db0 "f-bundled" (i 'bundled) :fails 10 :aspect :form)
                  {:id "r-logs-c" :aim (inst 'logs 'c) :against :demand :by "test" :at (f/at 5)
                   :text "c is no handler any more"}]))))

(defn- db [] @model)

(defn- instances []
  (set (map first (cq/q '[:find ?cn :in $ % :where (fabric-instance-of ?c ?g) [?c :entity/id ?cn]] (db) (s/vocab-rules)))))

(defn- violations
  "Every law row of `d`, by the names of its offenders — a pair law's two in name order, since
   which comes first is the engine's."
  [d]
  (set (for [v (law/check d) row (:offenders v)
             :let [names (mapv #(:entity/name (cq/entity d %)) row)]]
         [(:key v) (if (= :fabric/instance-twice (:key v)) (vec (sort names)) names)])))

(deftest the-pass-makes-one-instance-per-generic-and-chosen-element
  (testing "each generic stated of the handlers: one instance per handler, none for d"
    (is (every? (instances) (for [g '[logs terse bundled dormant] el '[a b c]] (inst g el))))
    (is (not-any? #(re-find #"/d$" %) (instances))))
  (testing "an element any number of generics choose carries one instance of each"
    (is (= 5 (count (filter #(.endsWith ^String % (str "@" (i 'a))) (instances))))))
  (testing "a generic choosing an element through two roles makes one instance of it, not two"
    (is (= #{(inst 'traced 'a) (inst 'traced 'b) (inst 'traced 'c)}
           (set (filter #(.startsWith ^String % (str (i 'traced) "@")) (instances))))))
  (testing "a generic with no selection makes none"
    (is (not-any? #(.startsWith ^String % (str (i 'unselected) "@")) (instances))))
  (testing "an instance is its generic's text, owned by its element and reading it alone"
    (let [[doc owner reads] (first (cq/q '[:find ?doc ?o ?r :in $ % ?c :where [?n :entity/id ?c] [?n :entity/doc ?doc]
                                           (fabric-claim-owner ?n ?u) [?u :entity/id ?o]
                                           (fabric-claim-reads ?n ?x) [?x :entity/id ?r]]
                                         (db) (s/vocab-rules) (inst 'logs 'b)))]
      (is (= ["The handler logs every request it answers." (i 'b) (i 'b)] [doc owner reads])))))

(deftest an-instance-is-wanted-through-its-generic
  (testing "the holder is wanted, so its instances are — though nothing else wants a, b or c"
    (is (contains? (f/names (db) :wanted) "holder"))
    (is (not-any? #{"a" "b" "c"} (f/names (db) :wanted))))
  (testing "a generic whose holder nothing wants leaves its instances unwanted: moot"
    (is (contains? (f/names (db) :moot) (inst 'dormant 'a)))))

(deftest an-instance-reads-as-any-claim
  (is (contains? (f/names (db) :live) (inst 'logs 'a)) "judged and holding: live")
  (is (contains? (f/names (db) :due) (inst 'logs 'b)) "never judged: due")
  (is (contains? (f/names (db) :moot) (inst 'logs 'c)) "its demand disputed: not wanted, so moot — still made"))

(deftest an-instance-takes-its-generic-s-form
  (is (contains? (f/names (db) :formed) (inst 'terse 'a)))
  (is (contains? (f/names (db) :compound) (inst 'bundled 'a)))
  (is (not (contains? (f/names (db) :live) (inst 'bundled 'a))))
  (is (not (contains? (f/names (db) :formed) (inst 'logs 'a)))))

(deftest the-laws
  (testing "the reference model: only the generic with no selection"
    (is (= #{[:fabric/generic-unselected ["unselected"]]} (violations (db)))))
  (testing "instances written by hand"
    (is (= #{[:fabric/instance-not-produced ["noted-f-wide"]]
             [:fabric/instance-not-produced ["noted-f"]]
             [:fabric/instance-not-produced ["noted-f-again"]]
             [:fabric/instance-reads-beyond-its-element ["noted-f-wide" "box"]]
             [:fabric/footprint ["noted-f-wide" "box"]]
             [:fabric/instance-unlike-its-generic ["noted-f" "noted"]]
             [:fabric/instance-unlike-its-generic ["noted-f-again" "noted"]]
             [:fabric/instance-twice ["noted-f" "noted-f-wide"]]
             [:fabric/instance-twice ["noted-f-again" "noted-f-wide"]]
             [:fabric/instance-twice ["noted-f" "noted-f-again"]]}
           (violations (built '[fukan.fabric.reference-model.generic-hand] []))))))

(deftest a-selection-reads-the-design-alone
  (doseq [sel ['[(fabric-wanted ?n)] '[(is ?n :fukan.fabric.claim/Claim)] '[(instance-of ?n ?g)]]]
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"selects through"
          (instantiation/instance-nodes
           (f/build '[] [] {"design" (facts/nodes->roots "test" [{:sort :fukan.common.vocab.grouping/Grouping :id "h"}
                                                                 {:sort :fukan.fabric.generic/Generic :id "g" :doc "x"
                                                                  :slots {:owner "h" :kind "guarantee" :source "judged" :select sel}}]
                                                         #{})})))
        (pr-str sel))))

(deftest a-selection-reading-what-a-producer-made-is-refused
  (let [design (facts/nodes->roots
                "test"
                [{:sort :fukan.common.vocab.grouping/Grouping :id "h"}
                 {:sort :fukan.fabric.generic/Generic :id "g" :doc "Every namespace with a function logs."
                  :slots {:owner "h" :kind "guarantee" :source "judged"
                          :select '[(contains ?n ?k) [?k :val/plane "code"]]}}]
                #{})
        code   (facts/nodes->roots
                "test"
                [{:sort :fukan.common.vocab.grouping/Grouping :id "ns" :slots {:child ["fn"]}}
                 {:sort :fukan.common.vocab.grouping/Grouping :id "fn"}]
                #{})]
    (testing "from the design alone it chooses nothing — and that is not left to read as satisfied"
      (is (empty? (instantiation/instance-nodes (f/build '[] [] {"design" design})))))
    (testing "the build refuses it, naming the generic and what only the whole model offers"
      (is (thrown-with-msg? clojure.lang.ExceptionInfo #"the generic g chooses 1 element\(s\) from the whole model but 0 from the design alone.*\"ns\""
            (pipeline/build-produced '[] {:planes {"design" design "code" code}} {"design" design}))))
    (testing "a selection the whole model answers as the design does is built"
      (let [design' (facts/nodes->roots
                     "test"
                     [{:sort :fukan.common.vocab.grouping/Grouping :id "h"}
                      {:sort :fukan.common.vocab.grouping/Grouping :id "svc" :slots {:child ["x"]}}
                      {:sort :fukan.common.vocab.grouping/Grouping :id "x"}
                      {:sort :fukan.fabric.generic/Generic :id "g" :doc "Every part of the service logs."
                       :slots {:owner "h" :kind "guarantee" :source "judged"
                               :select '[(contains ?s ?n) [?s :entity/id "svc"]]}}]
                     #{})]
        (is (some? (pipeline/build-produced '[] {:planes {"design" design' "code" code}} {"design" design'})))))))

;; ── rewording a generic stales every instance ────────────────────────────────

(defn- held-design
  "A design held as facts, with the generic `g` worded `text`, stated of the role r's players x and y."
  [text]
  (facts/nodes->roots
   "test"
   [{:sort :fukan.fabric.level/Level :id "lv-intent" :slots {:member ["goal"]}}
    {:sort :fukan.fabric.level/Level :id "lv-design" :slots {:above "lv-intent" :member ["holder" "svc"]}}
    {:sort :fukan.fabric.level/Level :id "lv-impl" :slots {:above "lv-design" :produced-on "code"}}
    {:sort :fukan.common.vocab.grouping/Grouping :id "goal"}
    {:sort :fukan.common.vocab.grouping/Grouping :id "holder"}
    {:sort :fukan.common.vocab.grouping/Grouping :id "x"}
    {:sort :fukan.common.vocab.grouping/Grouping :id "y"}
    {:sort :fukan.common.vocab.grouping/Grouping :id "svc" :slots {:child ["x" "y"]}}
    {:sort :fukan.common.vocab.role/Role :id "r" :slots {:plays ["x" "y"]}}
    {:sort :fukan.fabric.realizes/Realizes :id "holder-serves" :slots {:lower "holder" :upper "goal"}}
    {:sort :fukan.fabric.generic/Generic :id "g" :doc text
     :slots {:owner "holder" :kind "guarantee" :source "judged" :select '[(plays ?r ?n)]}}]
   #{}))

(deftest rewording-a-generic-stales-every-instance
  (let [before (built '[] [] {"design" (held-design "Every x answers.")})
        ev     [(f/evidence before "e-x" "g@x" :holds 10) (f/evidence before "e-y" "g@y" :holds 10)]
        judged (built '[] ev {"design" (held-design "Every x answers.")})
        reworded (built '[] ev {"design" (held-design "Every x answers at once.")})]
    (testing "judged at the generic's first wording, both instances are live"
      (is (= #{"g@x" "g@y"} (set (filter #{"g@x" "g@y"} (map :node (filter #(= :live (:status %))
                                                                           (:nodes (liveness/report judged {:code? true})))))))))
    (testing "the instance's digest is not the one its verdict traced"
      (is (not= (f/digest judged "g@x") (f/digest reworded "g@x"))))
    (testing "reworded, neither verdict stands: both are due again"
      (is (= #{"g@x" "g@y"} (set (map :node (filter #(and (#{"g@x" "g@y"} (:node %)) (= :due (:status %)))
                                                    (:nodes (liveness/report reworded {:code? true}))))))))))

(deftest the-reading-says-what-an-instance-is
  (let [r   (liveness/report (db) {:code? true})
        row (fn [nm] (first (filter #(= (inst (first nm) (second nm)) (:node %)) (:nodes r))))]
    (testing "an instance row names its generic, and its footprint holds it"
      (is (= (i 'logs) (:instance-of (row '[logs b]))))
      (is (some #{(i 'logs)} (:footprint (row '[logs b])))))
    (testing "an instance of an element with no code is not realized"
      (is (false? (:realized (row '[logs b])))))
    (testing "form is asked of the generic, never of each instance"
      (is (some #(and (= (i 'logs) (:claim %)) (:generic %)) (get-in r [:flags :unformed])))
      (is (not-any? #(= (inst 'logs 'b) (:claim %)) (get-in r [:flags :unformed]))))
    (testing "each generic, its holder and how many instances it made"
      (is (= {:holder (i 'holder) :instances 3}
             (select-keys (first (filter #(= (i 'logs) (:generic %)) (:generics r))) [:holder :instances]))))))

(deftest a-role-adds-no-structure
  (let [bare (f/build '[fukan.fabric.reference-model.generic-bare] [])]
    (testing "a role names its players by an edge from the role, so a player's digest is the one it
              has where no role names it"
      (is (= (f/digest bare "fukan.fabric.reference-model.generic-bare/a")
             (f/digest (db) (i 'a)))))
    (testing "and contains nothing: no player is inside it"
      (is (empty? (cq/q '[:find ?x :in $ % :where (contains ?r ?x) [?r :entity/name "handlers"]]
                        (db) (s/vocab-rules)))))))
