(ns fukan.canvas.core.rules-test
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.cozo.build :as build]
            [fukan.cozo.query :as cq]
            ;; loaded for its side-effect: registers the Cozo check engine so law/check dispatches to it
            [fukan.cozo.law :as law]
            [fukan.canvas.core.rules :as rules]
            [fukan.canvas.core.structure :as s :refer [defstructure]]
            ;; loaded for their side-effect: register the Operation↦Fn / Module↦Ns correspondence whose
            ;; `corresponds` pairing rule under test is generated from
            [fukan.common.extraction.clojure.operation]
            [fukan.common.extraction.clojure.module]))

(defstructure RuleThing
  "A fixture structure: a relation slot (→ a relation rule) + a law that reads over
   the vocab-derived rules (→ exercises check's auto-injection)."
  {:links [:* RuleThing]}
  (law "no rule-thing may be named \"forbidden\""
    {:key :rules-test/no-rule-thing-may-be-named
     :scope :global
     :offenders [?s]
     :where [(RuleThing ?s) (named ?s "forbidden")]}))

(defstructure Mod
  "A grouping fixture — a node whose :child relations place its members in a module
   (so (within ?e \"t\") resolves)."
  {:child [:* Any]})

;; instances under test
(RuleThing ^{:name "a"} rt-a)
(RuleThing ^{:name "b"} rt-b)
(Mod ^{:name "t"} rt-t {:child [rt-a rt-b]})

(RuleThing ^{:name "ok"} rt2-ok)
(RuleThing ^{:name "forbidden"} rt2-forbidden)

;; a DERIVED RELATION: a custom-bodied rule (a named shared join) — registered
;; into the live vocab and injected into every law/vocab-rules query, like a kind/relation rule
(s/defrelation :same-name
  "two distinct nodes that share a name"
  [?a ?b]
  [[?a :entity/name ?n] [?b :entity/name ?n] [(not= ?a ?b)]])

(RuleThing ^{:name "dup"} rt3-a)
(RuleThing ^{:name "dup"} rt3-b)
(RuleThing ^{:name "uniq"} rt3-c)

(deftest derives-kind-relation-and-substrate-rules
  (testing "the live vocab yields kind rules, relation rules, and the fixed substrate rules"
    (let [heads (set (map (comp first first) (s/vocab-rules)))]
      (is (contains? heads 'RuleThing) "a kind rule per structure tag")
      (is (contains? heads 'links)     "a relation rule per relation slot")
      (is (contains? heads 'within) "the vocab's by-name membership reading is present")
      (is (contains? heads 'named)))))

(deftest domain-query-equals-substrate-query
  (testing "a query over domain rules returns the same nodes as the hand-written substrate query"
    (let [db (build/vars->cozo [#'rt-a #'rt-b #'rt-t])
          rs (s/vocab-rules)
          via-rules (sort (cq/q '[:find [?n ...] :in $ %
                                 :where (RuleThing ?s) (within ?s "t") (named ?s ?n)]
                               db rs))
          via-substrate (sort (cq/q '[:find [?n ...]
                                     :where [?s :structure/of ::RuleThing]
                                            [?r :rel/kind :child] [?r :rel/from ?m] [?r :rel/to ?s]
                                            [?m :entity/name "t"] [?s :entity/name ?n]]
                                   db))]
      (is (= ["a" "b"] via-rules))
      (is (= via-substrate via-rules) "domain altitude ≡ substrate"))))

(deftest law-reads-via-injected-rules
  (testing "a law whose :where uses domain predicates fires correctly — check injects the rules"
    (let [db        (build/vars->cozo [#'rt2-ok #'rt2-forbidden])
          offenders (->> (law/check db)
                         (filter #(= "no rule-thing may be named \"forbidden\"" (:law %)))
                         (mapcat :offenders) (map first)
                         (map #(:entity/name (cq/entity db %)))
                         set)]
      (is (= #{"forbidden"} offenders)
          "the law selected the offender purely through (RuleThing ?s) + (named ?s \"forbidden\")"))))

(deftest defrelation-emits-an-injected-custom-rule
  (testing "defrelation registers a custom-bodied derived relation, injected into vocab-rules"
    (is (contains? (set (map (comp first first) (s/vocab-rules))) 'same-name)
        "the derived relation is a vocab rule, available to every law and query"))
  (testing "yields ONLY its custom rule — no spurious unary kind-rule (a derived relation has no instances)"
    (let [same-name-rules (filter #(= 'same-name (ffirst %)) (s/vocab-rules))]
      (is (seq same-name-rules))
      (is (every? #(= 2 (count (rest (first %)))) same-name-rules)
          "every `same-name` rule is the binary custom body; no unary (kind) rule slipped in")))
  (testing "the derived relation is callable at domain altitude over the injected rules"
    (let [db    (build/vars->cozo [#'rt3-a #'rt3-b #'rt3-c])
          pairs (cq/q '[:find ?na ?nb :in $ %
                       :where (same-name ?a ?b) [?a :entity/name ?na] [?b :entity/name ?nb]]
                     db (s/vocab-rules))]
      (is (= #{["dup" "dup"]} (set pairs))
          "only the two distinct same-named nodes pair — the custom predicate body fired"))))

(deftest corresponds-pairs-design-and-fact-across-the-containment-ladder
  (testing "root kinds pair by bridge; nested kinds pair by name within corresponding containers"
    (let [db (build/maps->cozo
              [{:entity/id "cm" :structure/of :fukan.common.vocab.code.module/Module :entity/name "infra-model"}
               {:entity/id "km" :structure/of :fukan.common.extraction.clojure.module/Ns :entity/name "fukan.infra.model" :val/extracted true}
               {:entity/id "co" :structure/of :fukan.common.vocab.code.operation/Operation :entity/name "load-model"}
               {:entity/id "ko" :structure/of :fukan.common.extraction.clojure.operation/Fn :entity/name "load-model" :val/extracted true}
               {:entity/id "stray" :structure/of :fukan.common.extraction.clojure.operation/Fn :entity/name "load-model" :val/extracted true}]
              [{:rel/id "r1" :rel/from [:entity/id "cm"] :rel/kind :child :rel/to [:entity/id "co"]}
               {:rel/id "r2" :rel/from [:entity/id "km"] :rel/kind :child   :rel/to [:entity/id "ko"]}])
          pairs (set (cq/q '[:find ?an ?bn :in $ %
                             :where (corresponds ?a ?b) [?a :entity/name ?an] [?b :entity/name ?bn]]
                           db (s/vocab-rules)))]
      (is (contains? pairs ["infra-model" "fukan.infra.model"]) "module pair corresponds via the bridge")
      (is (contains? pairs ["load-model" "load-model"]) "op pair corresponds by name within corresponding containers")
      (is (= 2 (count pairs)) "the un-contained same-named stray op does NOT correspond"))))

(deftest strata-rules-classify-provenance
  (testing "(fact ?n) / (design ?n) split nodes by the kernel provenance attribute"
    (let [db (build/maps->cozo
              [{:entity/id "d" :structure/of :fukan.common.vocab.code.operation/Operation :entity/name "d-op"}
               {:entity/id "f" :structure/of :fukan.common.vocab.code.operation/Operation :entity/name "f-op"
                :val/extracted true}]
              [])]
      (is (= #{"f-op"}
             (set (cq/q '[:find [?n ...] :in $ % :where (fact ?e) [?e :entity/name ?n]]
                        db rules/substrate-rules))))
      (is (= #{"d-op"}
             (set (cq/q '[:find [?n ...] :in $ % :where (design ?e) [?e :entity/name ?n]]
                        db rules/substrate-rules)))))))

(deftest a-declared-relation-nothing-feeds-is-empty-not-unknown
  (let [bare {:tag :fed-elsewhere :ns "t" :doc "d" :slots [] :laws [] :relation-element true}
        rule '[(fed-elsewhere ?a ?b) [?r :rel/from ?a] [?r :rel/kind :fed-elsewhere] [?r :rel/to ?b]]
        own  (fn [sdefs] (filter #(= 'fed-elsewhere (ffirst %)) (s/terms-of sdefs)))]
    (is (= [rule] (own [bare])) "it reads the edges of its name, and there are none")
    (is (= '[[(fed-elsewhere ?a ?b) (feeder ?a ?b)]]
           (own [bare (assoc bare :tag :feeder :relation-incl {:incl :sub :expr :fed-elsewhere})]))
        "once something feeds it, only that does")))

(deftest what-a-body-reads-is-told-by-name
  (testing "calls and closures, slots by attribute and by edge, and a path's steps, at any depth"
    (is (= #{"a" "b" "c" "d" "e" "f" "g" "h" "i" "kind" "from"}
           (s/relations-named '[(a ?x ?y) (not (b+ ?x ?y) (c ?x)) [(= ?x "z")]
                                (or [?x :val/d ?v] (and [?r :rel/kind :e] [?r :rel/from ?x]))
                                (path ?x [:cat :f [:* [:alt :g :h]] [:inv :i]] ?y)]))))
  (testing "a value written out names nothing"
    (is (= #{"source"} (s/relations-named '[[?c :val/source "computed"]])))
    (is (= #{"state"} (s/relations-named '[[?c :val/state :open]])))))
