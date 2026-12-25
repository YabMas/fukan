(ns fukan.common.extraction.clojure.module
  "Clojure grounding for the code `Module` vocabulary — the FACT vocabulary (`Ns`), the extraction that
   builds it, and the design↔Clojure CORRESPONDENCE (`Module ↦ Ns`, the twin ROOT).

   `Ns` is the codomain: the Clojure realization of a Module — an extracted namespace owning its
   functions. A namespace maps to a Module 1-on-1, so `Ns` reads no clj-kondo detail beyond its name and
   members. The essential `(correspond [Module ?m Ns ?ns] …)` pairs a canvas Module with its `Ns` twin —
   a canvas short-name is a separator-agnostic dotted suffix of the code namespace
   (`infra-model` ← `fukan.infra.model`) — into the ambient `corresponds`, the ROOT every `Operation ↦
   Fn` pairing nests within. The generic `Module` structure lives in `fukan.common.vocab.code.module`."
  (:require [fukan.canvas.core.substrate :as sub]
            [fukan.canvas.core.structure :as s :refer [defstructure]]
            [fukan.cozo.query :as cq]
            [fukan.common.extraction.clojure.method :refer [Method]]
            [fukan.common.extraction.clojure.operation :as operation :refer [Def Fn Keyword Row]]
            [fukan.common.vocab.code.module :as module :refer [Module]]))

;; ── the FACT vocabulary: a Clojure namespace ─────────────────────────────────
(defstructure Ns
  "The Clojure realization of a Module — an EXTRACTED namespace, owning its functions AND its
   methods via `:child` (a `contains` species). The fact-side root the design Module twins with
   by name.

   The container is HETEROGENEOUS for the same reason the design Module's is: a namespace holds
   more than one sort of code element. A method belongs to the namespace that writes it, never
   to the one that owns the surface it supplies, and the union is what makes that membership
   sayable — its generated target-type law being the teeth, not a formality.

   `:requires` names the project's namespaces its `ns` form does. `:calls` and `:fulfils` hold only
   between functions and methods, so a schema, a constant or a table of routes read from another
   namespace is a dependency nothing else records. It is in no digest: the namespace's
   `:digest/source` is taken over its `ns` form too, so a verdict traced before the relation was
   extracted stays current.

   `:uses` names the namespace's private functions that its own forms do — a value holding one, a
   top-level registration, a method supplying another namespace's multimethod. No function calls
   them there, so `:calls` cannot say it, and without it what the namespace does through such a form
   is read by nobody. It IS in the digest: a verdict on the namespace that was reached before the
   relation existed did not read those functions, and is not current.

   `:defines` names the vars it defines that are no functions, and `:refers` what its remaining forms
   do: a registration run when it loads. A `Def` is no `:child`, because membership is of what a
   design can declare and a `Def` realizes nothing. Both are in no digest, for the reason
   `:requires` is not. A law reads `:refers`, which is what a form names in any namespace, function or
   not; `:uses` is what a judgement of this one must read besides. `:draws`, `:passes` and `:rows`
   are what those forms do with keywords, as `Fn`'s, and in no digest for the same reason."
  {:child    [:* Fn Method]
   :uses     [:* Fn]
   :defines  [:* {:digest false} Def]
   :refers   [:* {:digest false} Def Fn]
   :requires [:* {:digest false} Ns]
   :draws    [:* {:digest false} Keyword]
   :passes   [:* {:digest false} Fn]
   :rows     [:* {:digest false} Row]}

  ;; ── the correspondence's TEETH, at the ROOT altitude ────────────────────────────────────────
  ;; The law rides `Ns` because `correspond` has no law position of its own: it lowers EXCLUSIVELY
  ;; to rules — definitional and conservative, which is THE TEST's verdict on it — so a denial
  ;; ABOUT a correspondence has to ride some structure, and the codomain declared beside it is the
  ;; honest one. Six across two files now, all of them the same shape — the pairing's coverage and
  ;; its uniqueness — which is close enough to a pattern that a law position on `correspond` is the
  ;; next real change here.
  (law "every modelled Module is realized by a namespace"
    ;; Without this, a Module that fails to pair is INVISIBLE. The Operation-level law
    ;; (fukan.common.extraction.clojure.operation) is scoped to modules that DID pair, so an
    ;; unpaired module takes everything inside it out of view along with itself. Measured on
    ;; nido: rename `nido.platform.charm-patch` to anything else and the operation law reports
    ;; nothing at all, while this one names the module. That scoping is deliberate — one cause,
    ;; one finding, at the altitude the cause lives at — and this law is what makes it safe.
    ;;
    ;; GATED on a namespace existing, for the reason Band's coverage law is gated on a band: a
    ;; build with no code root extracts nothing, and an ungated law would then report every
    ;; Module in the project. That is not a finding, it is the checker describing its own inputs.
    {:scope     :global
     :key       :correspondence/module-unrealized
     :offenders [?m]
     :rules     [[(some-ns ?ns) (is ?ns ::Ns)]]
     :where     [(some-ns ?_ns)
                 (is ?m Module) (design ?m)
                 (not-join [?m] (corresponds ?m ?ns))]})

  ;; ── the pairing must be one-to-one, in BOTH directions ──────────────────────────────────────
  ;; Matching by name is what makes adoption cheap — no module names the namespace realizing it —
  ;; and a name can match twice. When it does, everything downstream reads a pairing that is no
  ;; longer a pairing, and reads it SILENTLY: coverage counts a module realized when the code that
  ;; realized it was somebody else's, and the public-unaccounted law counts a namespace adopted so
  ;; every unmodelled function in it drops out of view. Measured on nido: `notion-views` matched
  ;; both `nido.notion.views` and the bb-task wrapper `tasks.nido-notion-views`, because `-` and
  ;; `.` normalize alike and the wrapper's name ends in the production one. Four laws found
  ;; nothing; the ambiguity was visible only in the correspondence card's `ambiguous:` count,
  ;; which nothing gates on.
  ;;
  ;; Two laws rather than one, because the two directions are two different edits. A module
  ;; matching twice is fixed by a name that picks one; a namespace matched twice is fixed by
  ;; deciding which of two design boundaries owns it. Each also occurs alone: the first when one
  ;; module's name suffixes two namespaces, the second when two module names suffix one namespace.
  ;;
  ;; Ordered by name (`<`) so one ambiguity is one finding rather than the same pair twice.
  (law "a modelled Module is realized by at most one namespace"
    {:scope     :global
     :key       :correspondence/module-ambiguous
     :offenders [?m ?ns1 ?ns2]
     :where     [(is ?m Module) (design ?m)
                 (corresponds ?m ?ns1) (corresponds ?m ?ns2)
                 (named ?ns1 ?n1) (named ?ns2 ?n2)
                 [(< ?n1 ?n2)]]})

  (law "a namespace realizes at most one Module"
    {:scope     :global
     :key       :correspondence/namespace-ambiguous
     :offenders [?ns ?m1 ?m2]
     :where     [(is ?ns ::Ns)
                 (corresponds ?m1 ?ns) (corresponds ?m2 ?ns)
                 (named ?m1 ?n1) (named ?m2 ?n2)
                 [(< ?n1 ?n2)]]}))

;; ── the correspondence: the ENTIRE Module ↔ Ns bridge (the twin ROOT) ────────
;; Matching is a flat identity query — a canvas short-name is a separator-agnostic dotted suffix of the
;; code namespace. Realization is the single-slot map `{:child :child}`: every design member is realized
;; by a same-role fact member. This pairing is the ROOT the Operation↦Fn correspondence nests within
;; (its match joins into the ambient `corresponds`). Coverage is a READING of the join, not a law.
(s/correspond [Module ?m Ns ?ns]
  [(named ?m ?mn) (named ?ns ?nn)
   [(name-match :qualified-suffix ?mn ?nn)]]
  {:child :child})


;; ── the ADOPTION frontier: the readings that make INCREMENTAL adoption navigable ──────────────
;; A project adopts fukan one module at a time, LEAF-UPWARD: `Operation :delegates` may only target an
;; authored Operation, so the adopted set is downward-closed under delegation BY CONSTRUCTION — a module
;; is adoptable only once everything it delegates to is already modelled. These readings serve that order.
;; They are READINGS, not laws: an unadopted namespace is not an offender, it is simply not yet claimed.

;; `adopted` names the claim itself — the Ns half of a live `Module ↦ Ns` pairing — so a coverage reading
;; can be relativized to the claimed region instead of asserting total coverage over the whole codebase.
;; Two consumers: `adopted-namespaces` below, and the public-unaccounted LAW
;; (fukan.common.extraction.clojure.operation), which reaches it BY NAME through datalog injection —
;; no require, hence no compile cycle back from the Operation fragment into this one.
(s/defrelation :adopted
  "Code namespace ?ns is CLAIMED by the model — the Ns half of a live `Module ↦ Ns` pairing."
  [?ns]
  [(is ?ns ::Ns) (corresponds ?_m ?ns)])

(s/defrelation :ns-depends
  "Namespace ?a depends on ?b — the extracted DEMAND and SUPPLY graphs at namespace altitude: ?a
   owns something that CALLS one ?b owns, or something that FULFILS one ?b owns, or ?a REQUIRES
   ?b, which is what covers a use that is no call: a value read, or anything used from a `def` or
   the top level. Intra-project only: extraction resolves both between extracted nodes, so calls into libraries are not edges
   here (they surface as `:performs` effects) and neither are methods on a library's multimethod.

   Supply is a dependency in the direction that surprises people, which is exactly why it needs
   stating: a namespace writing a `defmethod` depends on the namespace that owns the multimethod,
   and never the reverse. It is also the direction no call edge can carry — a method is invoked
   through the surface, never by name — so without this clause the dependency exists in the code
   and nowhere in the graph.

   Its design-side counterpart `module-depends` (fukan.common.vocab.code.subsystem) is built from
   authored `:delegates` and `fulfils` and so says nothing until a region is modelled; this one
   needs no authoring at all and is visible the moment extraction runs. That is what makes it the
   SCOUTING instrument — the leaves of an entirely unmodelled codebase are readable before a line
   is authored.

   Three bodies rather than one `or-join`, because they are independent readings of the same
   altitude; the union is what a multi-bodied rule already means. The first two stay beside the
   third for a var used by its full name, which needs no require. Neither of them needs a sort guard on
   the member it walks: `contains` reaches a function or a method only from its namespace."
  [?a ?b]
  [(is ?a ::Ns) (contains ?a ?f) (calls ?f ?g)   (contains ?b ?g) (is ?b ::Ns) [(not= ?a ?b)]]
  [(is ?a ::Ns) (contains ?a ?m) (fulfils ?m ?g) (contains ?b ?g) (is ?b ::Ns) [(not= ?a ?b)]]
  [(is ?a ::Ns) (requires ?a ?b) [(not= ?a ?b)]])

(defn ns-dependencies
  "The complete CODE-side namespace dependency graph as a set of [from to] name pairs."
  [db]
  (set (cq/q '[:find ?an ?bn :in $ %
               :where (ns-depends ?a ?b) [?a :entity/name ?an] [?b :entity/name ?bn]]
             db (s/vocab-rules))))

(defn adopted-namespaces
  "The names of the code namespaces the model has CLAIMED — the adopted region."
  [db]
  (set (cq/q '[:find [?n ...] :in $ %
               :where (adopted ?ns) [?ns :entity/name ?n]]
             db (s/vocab-rules))))

(defn adoption-frontier
  "The FRONTIER: [adopted-ns unadopted-ns] name pairs where adopted code calls out into code the
   model does not yet claim.

   This is the blind spot leaf-upward adoption cannot see any other way. An adopted Operation whose
   code calls into an unadopted namespace carries NO `:delegates` edge — the slot may only target an
   authored Operation, so the edge is unauthorable — and no `realized-delegates` either, since that
   needs both ends paired. The model therefore asserts the operation delegates to nothing, and
   nothing contradicts it. This reading is that contradiction: both the check that a module you
   called a leaf really is one, and the ranked worklist of what to adopt next."
  [db]
  (set (cq/q '[:find ?an ?bn :in $ %
               :where (ns-depends ?a ?b) (adopted ?a) (not (adopted ?b))
                      [?a :entity/name ?an] [?b :entity/name ?bn]]
             db (s/vocab-rules))))

(defn adoption-candidates
  "Unadopted namespaces that are LEAVES — they depend on no other namespace in the project, so
   modelling one drags nothing else in — as [name fan-in] pairs, most depended-upon first.

   Fan-in is the ranking because adopting a high-fan-in leaf unblocks the most callers for the next
   step: this is where a leaf-upward adoption starts. The leaf PREDICATE is datalog (a negated
   `ns-depends`); only the ordering is Clojure, over the edge set datalog already returned."
  [db]
  (let [in-deg (frequencies (map second (ns-dependencies db)))]
    (->> (cq/q '[:find [?n ...] :in $ %
                 :where (is ?ns ::Ns) (not (adopted ?ns))
                        (not-join [?ns] (ns-depends ?ns ?_b))
                        [?ns :entity/name ?n]]
               db (s/vocab-rules))
         (map (fn [n] [n (get in-deg n 0)]))
         (sort-by (juxt (comp - second) first))
         vec)))

(defn extract-module
  "Build an extracted `Ns` InstanceValue named `mname` owning the functions named by `op-ids` (their
   natural-key ids) via `:child`, requiring the namespaces `required` (theirs, which are their
   names), and using in its own forms the private functions `used` (theirs) — `substrate/Ref`s the
   assembler resolves to the roots.
   `def-ids` are the definitions it holds that are no functions (`:defines`), `refer-ids` what its
   other forms name (`:refers`), `keyword-readings` what they do with keywords.
   Provenance (`:val/extracted`) is stamped by the BUILD at the merge (`substrate/stamp-stratum`), not here."
  [mname op-ids required used def-ids refer-ids keyword-readings]
  (sub/->InstanceValue ::Ns (str mname) nil nil
                       (cond-> (into [{:rk :child :card :many :targets (mapv sub/->Ref op-ids)}
                                      {:rk :requires :card :many :targets (mapv sub/->Ref required)}]
                                     (operation/keyword-clauses keyword-readings))
                         (seq used) (conj {:rk :uses :card :many :targets (mapv sub/->Ref used)})
                         (seq def-ids)   (conj {:rk :defines :card :many :targets (mapv sub/->Ref def-ids)})
                         (seq refer-ids) (conj {:rk :refers :card :many :targets (mapv sub/->Ref refer-ids)}))
                       false))
