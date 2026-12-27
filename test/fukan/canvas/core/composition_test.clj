(ns fukan.canvas.core.composition-test
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.cozo.query :as cq]
            [fukan.cozo.build :as build]
            [fukan.cozo.law :as law]
            [fukan.canvas.core.lens :as lens]
            [fukan.canvas.core.structure :as s :refer [defstructure]]
            [fukan.common.vocab.code.module]
            [fukan.common.vocab.code.operation :refer [Operation]]))

(defn- offenders-of [db law-desc]
  (->> (law/check db)
       (filter #(= law-desc (:law %)))
       (mapcat :offenders) (map first)
       (map #(:entity/name (cq/entity db %)))
       set))

;; ── realization fixtures ────────────────────────────────────────────────────
(defstructure Note
  "A base concept with a Bool discriminant."
  {:flag :boolean})

(defstructure Flagged
  "A derived sort: a Note whose flag is true — derived membership, NO constructor."
  (eq [(is ?e Note) [?e :val/flag true]]))

(deftest eq-parsed-and-no-constructor
  (testing "(eq …) registers the where-clauses and emits no constructor var"
    (is (= '[(is ?e :fukan.canvas.core.composition-test/Note) [?e :val/flag true]]
           (:eq (s/structure-by-tag ::Flagged))))
    (is (not (contains? (ns-interns 'fukan.canvas.core.composition-test) 'Flagged))
        "a derived sort defines no constructor (it is never instantiated)")))

(Note nt-on  {:flag true})
(Note nt-off {:flag false})

(deftest eq-membership-is-derived
  (testing "(Flagged ?e) returns exactly the flag=true Notes"
    (let [db    (build/vars->cozo [#'nt-on #'nt-off])
          names (set (cq/q '[:find [?nm ...] :in $ %
                            :where (Flagged ?e) [?e :entity/name ?nm]]
                          db (s/vocab-rules)))]
      (is (= #{"nt-on"} names)))))

;; compound: a derived sort whose rule references another derived rule (the Inspect shape)
(defstructure Holder
  "A base concept holding a Note."
  {:holds Note})
(defstructure FlaggedHolder
  "Derived: a Holder holding a Flagged Note — a rule that references another derived rule."
  (eq [(Holder ?e) [?r :rel/from ?e] [?r :rel/kind :holds] [?r :rel/to ?n] (Flagged ?n)]))

(Holder hold-on  {:holds nt-on})
(Holder hold-off {:holds nt-off})

(deftest eq-rule-references-another-eq-rule
  (testing "FlaggedHolder derives via Flagged — the inspect-over-signal composition"
    (let [db    (build/vars->cozo [#'nt-on #'nt-off #'hold-on #'hold-off])
          names (set (cq/q '[:find [?nm ...] :in $ %
                            :where (FlaggedHolder ?e) [?e :entity/name ?nm]]
                          db (s/vocab-rules)))]
      (is (= #{"hold-on"} names)))))

;; ── coproduct fixtures: a closed sum + a totality law ───────────────────────
(defstructure Sum
  "A closed coproduct discriminated by :kind; totality asserted by a law."
  {:kind :string}
  (law "every Sum is a VariantA or a VariantB"
    {:key :composition-test/every-sum-is-a-varianta-or
     :offenders [?s]
     :where [(not (VariantA ?s)) (not (VariantB ?s))]}))
(defstructure VariantA "Derived variant: kind = a." (eq [(is ?e Sum) [?e :val/kind "a"]]))
(defstructure VariantB "Derived variant: kind = b." (eq [(is ?e Sum) [?e :val/kind "b"]]))

(Sum sum-a {:kind "a"})
(Sum sum-b {:kind "b"})
(Sum sum-c {:kind "c"})   ; neither variant → totality violation

(deftest closed-sum-totality-has-teeth
  (testing "a Sum matching no variant is caught by the totality law"
    (let [db (build/vars->cozo [#'sum-a #'sum-b #'sum-c])]
      (is (= #{"sum-c"} (offenders-of db "every Sum is a VariantA or a VariantB"))))))

;; ── derived-sort guard ──────────────────────────────────────────────────

(defn- throws-eq-msg?
  "True when evaluating `form` throws an exception (possibly wrapped in a
   CompilerException) whose cause chain names the `(eq …)` form — which both guard
   messages do, one for combining it with slots/reader/^:value and one for declaring
   it twice."
  [form]
  (try (eval form) false
       (catch Exception e
         (boolean (some #(re-find #"\(eq" (or (.getMessage %) ""))
                        (take-while some? (iterate #(.getCause %) e)))))))

(deftest eq-sort-rejects-extra-clauses
  (testing "(eq …) may not be combined with slots/reader/^:value"
    (is (throws-eq-msg?
          '(fukan.canvas.core.structure/defstructure BadRealized "d"
             (eq [(Note ?e)])
             {:x :boolean}))
        "eq + slot is rejected — nothing carries a derived sort's tag, so nothing could
         hold the slot's value")
    (is (throws-eq-msg?
          '(fukan.canvas.core.structure/defstructure BadRealized3 "d"
             (eq [(Note ?e)])
             (eq [(Note ?e)])))
        "multiple eq is rejected"))
  (testing "a LAW is allowed: it scopes through the membership rule, which is what a derived sort has"
    (is (false? (throws-eq-msg?
                  '(fukan.canvas.core.structure/defstructure OkRealizedLaw "d"
                     (eq [(Note ?e)])
                     (law "fine" {:key :composition-test/fine :offenders [?e] :where [[?e :entity/name "z"]]})))))))

;; ── transitive closure fixtures: a delegates chain a → b → c ────────────────

(declare op-b op-c)
(Operation ^{:name "comp-a"} op-a {:delegates [op-b]})
(Operation ^{:name "comp-b"} op-b {:delegates [op-c]})
(Operation ^{:name "comp-c"} op-c {:performs [:io]})
(Operation ^{:name "comp-throws"} op-throws {:performs [:throws]})

(defn- names [db eids] (set (map #(:entity/name (cq/entity db %)) eids)))

(deftest delegates-closure-rule-is-generated
  (testing "the delegates+ closure is compiler-minted — no declaration anywhere"
    (let [db    (build/vars->cozo [#'op-a #'op-b #'op-c])
          reach (fn [n] (set (cq/q '[:find [?b ...] :in $ % ?an
                                     :where [?a :entity/name ?an] (delegates+ ?a ?b)]
                                   db (s/vocab-rules) n)))]
      (is (= #{"comp-b" "comp-c"} (names db (reach "comp-a"))) "a reaches b and c transitively")
      (is (= #{"comp-c"}          (names db (reach "comp-b"))) "b reaches c")
      (is (empty? (reach "comp-c")) "c delegates to nothing"))))

(deftest effectful-is-a-property-of-directly-effectful-ops
  (testing "the effectful defrelation selects ops that directly perform any effect"
    (let [db  (build/vars->cozo [#'op-a #'op-b #'op-c #'op-throws])
          eff (set (cq/q '[:find [?o ...] :in $ % :where (effectful ?o)] db (s/vocab-rules)))]
      (is (= #{"comp-c" "comp-throws"} (names db eff))
          ":throws is an effect; consumers that only care about a subset filter downstream"))))

(deftest via-composes-a-property-along-a-transitive-relation
  (testing "(via :delegates Operation effectful) = ops that transitively delegate to a directly-effectful op"
    (let [db    (build/vars->cozo [#'op-a #'op-b #'op-c])
          focus (lens/focus-nodes db '[(via :delegates Operation effectful)])]
      (is (= #{"comp-a" "comp-b"} (names db focus))
          "a and b reach the effectful c through delegation; c reaches no effectful op via delegation"))))

(deftest the-extracted-calls-relation-marked-transitive-earns-its-closure
  (testing "the :calls slot (extracted-actuals, never authored) gets its calls+ closure from the compiler"
    (let [db (build/maps->cozo
              [{:entity/id "ca" :structure/of :fukan.common.vocab.code.operation/Operation :entity/name "ca"}
               {:entity/id "cb" :structure/of :fukan.common.vocab.code.operation/Operation :entity/name "cb"}
               {:entity/id "cc" :structure/of :fukan.common.vocab.code.operation/Operation :entity/name "cc"}]
              [{:rel/id "r-ab" :rel/from [:entity/id "ca"] :rel/kind :calls :rel/to [:entity/id "cb"]}
               {:rel/id "r-bc" :rel/from [:entity/id "cb"] :rel/kind :calls :rel/to [:entity/id "cc"]}])
          reach (fn [n] (set (map first (cq/q '[:find ?bn :in $ % ?an
                                                :where [?a :entity/name ?an] (calls+ ?a ?b) [?b :entity/name ?bn]]
                                              db (s/vocab-rules) n))))]
      (is (= #{"cb" "cc"} (reach "ca")) "ca reaches cb and cc transitively via the calls graph")
      (is (= #{"cc"} (reach "cb")) "cb reaches cc")
      (is (empty? (reach "cc")) "cc calls nothing"))))

(deftest path-clause-composes-relations-with-star-closure
  (testing "(path ?op [:cat [:* :calls] :performs] ?effect) composes zero-or-more calls with performs"
    (let [db (build/maps->cozo
              [{:entity/id "pa" :structure/of :fukan.common.vocab.code.operation/Operation :entity/name "pa"}
               {:entity/id "pb" :structure/of :fukan.common.vocab.code.operation/Operation :entity/name "pb"}
               {:entity/id "pc" :structure/of :fukan.common.vocab.code.operation/Operation :entity/name "pc"}
               {:entity/id "io" :structure/of :fukan.common.vocab.code.effect/Effect :val/name "io"}]
              [{:rel/id "p-ab" :rel/from [:entity/id "pa"] :rel/kind :calls :rel/to [:entity/id "pb"]}
               {:rel/id "p-bc" :rel/from [:entity/id "pb"] :rel/kind :calls :rel/to [:entity/id "pc"]}
               {:rel/id "p-cio" :rel/from [:entity/id "pc"] :rel/kind :performs :rel/to [:entity/id "io"]}])
          reached (set (cq/q (vec (concat '[:find [?opn ...] :in $ % :where]
                                           (s/expand-clauses '[(path ?op [:cat [:* :calls] :performs] ?effect)
                                                               [?op :entity/name ?opn]
                                                               (is ?effect :fukan.common.vocab.code.effect/Effect) [?effect :val/name "io"]])))
                              db (s/vocab-rules)))]
      (is (= #{"pa" "pb" "pc"} reached)
          ":calls* includes the zero-hop operation that directly performs the effect"))))

(deftest query-expands-path-after-parameter-substitution
  (testing "a path endpoint can be supplied through :in without corrupting the or-join helper"
    (let [db (build/maps->cozo
              [{:entity/id "qa" :structure/of :fukan.common.vocab.code.operation/Operation :entity/name "qa"}
               {:entity/id "qb" :structure/of :fukan.common.vocab.code.operation/Operation :entity/name "qb"}
               {:entity/id "qio" :structure/of :fukan.common.vocab.code.effect/Effect :val/name "io"}]
              [{:rel/id "q-ab" :rel/from [:entity/id "qa"] :rel/kind :calls :rel/to [:entity/id "qb"]}
               {:rel/id "q-bio" :rel/from [:entity/id "qb"] :rel/kind :performs :rel/to [:entity/id "qio"]}])
          qa (ffirst (cq/q '[:find ?o :where [?o :entity/name "qa"]] db))]
      (is (= #{"io"}
             (set (cq/q '[:find [?en ...] :in $ ?op
                          :where (path ?op [:cat [:* :calls] :performs] ?effect)
                                 (is ?effect :fukan.common.vocab.code.effect/Effect) [?effect :val/name ?en]]
                        db qa)))))))

(deftest lens-focus-expands-path-clauses
  (testing "lens selections can compose a path without minting a named reaches-effect relation"
    (let [db (build/vars->cozo [#'op-a #'op-b #'op-c])
          focus (lens/focus-nodes db '[(Operation ?n)
                                       (path ?n [:cat [:* :delegates] :performs] ?effect)
                                       (is ?effect :fukan.common.vocab.code.effect/Effect) [?effect :val/name "io"]])]
      (is (= #{"comp-a" "comp-b" "comp-c"} (names db focus))
          "delegates* includes the directly effectful operation as the zero-hop case"))))

(defstructure PathMark
  "A test-only path target."
  {:kind :string})

(defstructure PathNode
  "A test-only node with a transitive edge and a terminal mark."
  {:next [:* {:transitive true} PathNode]
   :marks [:* PathMark]})

(PathMark pmark-io {:kind "io"})
(declare pnode-b pnode-c)
(PathNode pnode-a {:next [pnode-b]})
(PathNode pnode-b {:next [pnode-c]})
(PathNode pnode-c {:marks [pmark-io]})

(defstructure PathAudit
  "Flags test nodes that reach a mark through relation composition."
  (law "operation reaches io"
    {:key :composition-test/operation-reaches-io
     :scope ::PathNode
     :offenders [?o]
     :where [(path ?o [:cat [:* :next] :marks] ?mark)
             (is ?mark PathMark) [?mark :val/kind "io"]]}))

(deftest laws-expand-path-clauses
  (testing "laws use the same path composition authoring layer as readings"
    (let [db (build/vars->cozo [#'pmark-io #'pnode-a #'pnode-b #'pnode-c])
          offenders (->> (law/check db)
                         (filter #(= "operation reaches io" (:law %)))
                         (mapcat :offenders)
                         (map first)
                         (names db)
                         set)]
      (is (= #{"pnode-a" "pnode-b" "pnode-c"} offenders)))))

(deftest not-filter-step
  ;; [:cat :calls [:not public] :calls] — a call, a ¬public waypoint, a call
  (let [cs (s/expand-clauses '[(path ?a [:cat :calls [:not public] :calls] ?b)])]
    ;; two hops through one fresh mid var, with a negated predicate call on the mid
    (is (= 3 (count cs)))
    (let [[c1 cnot c2] cs
          mid (nth c1 2)]
      (is (= (list 'calls '?a mid) c1))
      (is (= (list 'not (list 'public mid)) cnot))
      (is (= (list 'calls mid '?b) c2)))))

(deftest inv-step
  ;; [:cat :contains :delegates [:inv :contains]] — down, across, back up
  (let [cs (s/expand-clauses '[(path ?m [:cat :contains :delegates [:inv :contains]] ?n)])]
    (is (= 3 (count cs)))
    (let [[c1 c2 c3] cs]
      (is (= 'contains (first c1)))
      (is (= 'delegates (first c2)))
      ;; inverse hop: the rule's FIRST arg is the path's target
      (is (= (list 'contains '?n (nth c2 2)) c3)))))

(deftest inv-rejects-compound
  (is (thrown? clojure.lang.ExceptionInfo
        (s/expand-clauses '[(path ?a [:inv [:cat :x :y]] ?b)]))))

(deftest not-is-zero-width
  ;; a filter step never terminates a path: trailing [:not p] throws (nothing to bind ?to)
  (is (thrown? clojure.lang.ExceptionInfo
        (s/expand-clauses '[(path ?a [:cat :calls [:not public]] ?b)]))))
