(ns fukan.common.extraction.clojure.operation
  "Clojure grounding for the code `Operation` vocabulary — the FACT vocabulary (`Fn`), the extraction that
   builds it from clj-kondo var-definitions, and the design↔Clojure CORRESPONDENCE (`Operation ↦ Fn`).

   `Fn` is the codomain: the Clojure realization of an Operation — an extracted `defn`/`defn-`/`defmulti`
   with its call graph and its metadata conventions (`defn-`, `^:export`, `^:test-support`). It is a
   SPECIFIC language's construct, so it lives here, not in the language-neutral vocabulary.

   The correspondence is the essential `(correspond [Operation ?op Fn ?fn] match realization-map)`: the
   MATCH is a flat identity query (same name inside corresponding containers — publicness is a future
   LAW, not match logic), and the REALIZATION MAP names, per design slot, the pure fact-graph path that
   realizes it (`:in↦:in`, `:out↦:out`, delegation through non-public interior, effects to call-graph
   depth). Coverage — unrealized/unaccounted/drifted — is a READING of the pairing join (`drift`/
   `encapsulation`/`type-drift` in dev/user.clj), no longer a set of generated carrier/coverage/relation-map
   demand laws.

   The generic `Operation` structure — pure, language-neutral identity — lives in
   `fukan.common.vocab.code.operation`."
  (:require [fukan.canvas.core.substrate :as sub]
            [clojure.string :as str]
            [clojure.tools.reader :as reader]
            [fukan.canvas.core.structure :as s :refer [defstructure defrelation]]
            [fukan.cozo.query :as cq]
            [fukan.common.typing.malli :refer [Schema]]
            [fukan.common.vocab.code.effect :refer [Effect]]
            [fukan.common.vocab.code.operation :as operation :refer [Operation]]))

;; ── the FACT vocabulary: a Clojure function ──────────────────────────────────
(defstructure ^:value Parameter
  "The name one positional parameter is written under: a value, so every function taking a `conn`
   takes the one node, and a law starts from the name."
  {:value :string})

(def ^:private parameter-tag
  "The Parameter value tag, used through the same canonical value-construction path as Schema."
  ::Parameter)

(defn parameters
  "The names written in the parameter vectors `arities`, each once, in order. A destructured
   parameter has no name of its own, and what it takes out of a map was not handed over under one,
   so neither is here; nor is `_`, or the rest of the arguments. `x :- T` is `x`."
  [arities]
  (into []
        (comp (mapcat (fn [params]
                        (loop [[p & more] (take-while #(not= '& %) params), names []]
                          (cond
                            (nil? p) names
                            (= :- (first more)) (recur (drop 2 more) (conj names p))
                            :else (recur more (conj names p))))))
              (filter simple-symbol?)
              (map str)
              (remove #(str/starts-with? % "_"))
              (distinct))
        arities))

(defn- read-parameters
  "One parameter vector as clj-kondo spells it (`:arglist-strs`), as data: nil for one that will
   not read. Only its symbols matter, so an alias is read as the name it is written under."
  [spelled]
  (try
    (binding [reader/*alias-map* identity, reader/*read-eval* false
              reader/*data-readers* (fn [tag] #(tagged-literal tag %))]
      (reader/read-string spelled))
    (catch Exception _ nil)))

(defn parameter-clause
  "The `:takes` clause for the parameters `names`, or nil for none."
  [names]
  (when (seq names)
    {:rk :takes :card :many
     :targets (mapv #(s/value-literal->iv parameter-tag %) names)}))

(defstructure ^:value Keyword
  "A keyword the code writes down, without its colon: a value, so every form writing one names the one
   node."
  {:value :string})

(def ^:private keyword-tag
  "The Keyword value tag, used through the same canonical value-construction path as Schema."
  ::Keyword)

(defstructure Fn
  "The Clojure realization of an Operation — an EXTRACTED function (`defn`/`defn-`/`defmulti`), stamped
   by the build. Carries the same input/output/effect shape as the design `Operation` (so the two agree
   by structure) PLUS Clojure's own constructs: the actual `:calls` graph (extraction's actuals — the
   design side authors `:delegates`, never this), and the metadata conventions that mark a public
   surface (`:private` ← `defn-`, `:export` ← `^:export`, `:test-support` ← `^:test-support`), and
   `:observational` ← `^:observational`, a monitoring function whose own recording effects are not
   counted (`fukan.common.extraction.clojure.effect/observational-effects`).

   `:uses` names the private functions it reaches without calling them: through a value of its
   namespace that holds them, as a table of handlers does. It is no call — a law over the call graph
   reads `:calls` alone — but what the function does goes through it, so a judgement of it reads
   them too. It follows any chain of values, within the namespace, and it IS in the digest.

   `:refers` names the definitions its body does that are no functions (`Def`): a value it reads, a
   schema its signature is written in. It is no call either, and unlike `:uses`
   it is what the body itself names, one step and in any namespace: the relation a law reads
   (`reaches`). It is in no digest: the function's `:digest/source` is taken over the text that names
   them, so a verdict traced before the relation was extracted stays current.

   `:takes` names its positional parameters, over all its arities. A signature says what KIND of
   thing an argument is, and a project that keeps one name for one thing says there WHICH: the
   connection, the clock, the caller. It is in no digest either, for the same reason.

   What is handed over in a map, or found through a table, has no parameter to name it. There the
   code writes a keyword, and three relations say what for; none is in a digest, for that reason too.
   `:draws` names the keys its arguments are asked for, destructured or looked up: what it takes
   without a parameter of that name. `:passes` leads to a function it calls with a keyword written in
   the call, which labels the relation. `:rows` are the maps it writes that hold a function beside
   keywords (`Row`)."
  {:signature    [:? Schema]                     ; the whole function type, as the annotation wrote it
   :performs     [:* Effect]                     ; the effects it performs (extracted)
   :calls        [:* Fn]                         ; the ACTUAL call graph (calls+ is the compiler's)
   :uses         [:* Fn]                         ; private functions reached through a value it reads
   :refers       [:* {:digest false} Def]        ; the values, schemas and types it names
   :takes        [:* {:digest false} Parameter]  ; the names of its positional parameters
   :draws        [:* {:digest false} Keyword]    ; the keys it takes out of its arguments
   :passes       [:* {:digest false} Fn]         ; what it hands a keyword, labelled with it
   :rows         [:* {:digest false} Row]        ; the maps it writes a function in beside keywords
   :signature-unread [:? :boolean]               ; it WRITES a signature the dialect cannot read
   :private      [:? :boolean]                   ; public/internal — the module's surface
   :export       [:? :boolean]                   ; intentionally public for MECHANISM (^:export)
   :test-support [:? :boolean]                   ; intentionally public for TEST-SUPPORT (^:test-support)
   :observational [:? :boolean]}                 ; monitoring: its own :io/:state not counted (^:observational)

  ;; ── the correspondence's TEETH, at the OPERATION altitude ───────────────────────────────────
  ;; Rides `Fn` for the reason the root law rides `Ns`: `correspond` lowers exclusively to rules,
  ;; so a denial about a correspondence rides the codomain declared beside it. See the note on
  ;; `Ns` in fukan.common.extraction.clojure.module.
  (law "every modelled Operation in a realized Module is realized by a function"
    ;; This is `drift` — until now a READING nothing enforced. The model could claim an Operation
    ;; that no function realized and every gate stayed green, which made an adopted module's
    ;; specification decorative: rename the function and nothing anywhere said so.
    ;;
    ;; SCOPED to Operations whose owning Module pairs, which is both the gate and the altitude
    ;; rule. As a gate it is exact — a build with no code root pairs no Module, so the law is
    ;; vacuous without naming extraction at all. As an altitude rule it keeps one cause to one
    ;; finding: when a whole module fails to pair, the module-level law names the module rather
    ;; than this one naming every operation inside it.
    ;;
    ;; The owning Module needs no sort guard. `contains` reaches an Operation only from its
    ;; Module (a Subsystem holds Modules, not Operations), and `corresponds` pins it the rest of
    ;; the way — which also spares this namespace from naming `Module`, whose namespace requires
    ;; THIS one and so cannot be required back.
    {:scope     :global
     :key       :correspondence/operation-unrealized
     :offenders [?op ?m]
     :where     [(is ?op Operation) (design ?op)
                 (contains ?m ?op) (corresponds ?m ?_ns)
                 (not-join [?op] (corresponds ?op ?fn))]})

  (law "every public function in an adopted namespace is modelled by an Operation"
    ;; The law above says the design claims nothing the code lacks; this one says the code
    ;; exposes nothing the design has not claimed. Together they are what makes a module's
    ;; specification its surface rather than a subset of it — without this half, adopting a
    ;; namespace and modelling three of its ten public functions reads as a complete claim.
    ;;
    ;; RELATIVIZED to `adopted` namespaces — the Ns half of a live pairing. Unrelativized this
    ;; asserts total coverage of the project's public surface, which is true only of a fully
    ;; adopted codebase and is the premise incremental adoption denies. Scoped, it says: within
    ;; the region the model has claimed, this much surface is unaccounted for. The UNCLAIMED half
    ;; is not a gap at all — it is `adoption-frontier`'s business.
    ;;
    ;; `public` is POLICY and appears only here and in the delegation path, never in match logic:
    ;; an Operation realized by a PRIVATE function still pairs, so it is not an offender of this
    ;; law, and the two ways out of a finding are the two honest ones — model the function as
    ;; intent, or make it `defn-`.
    {:scope     :global
     :key       :correspondence/public-unaccounted
     :offenders [?fn ?ns]
     :where     [(public ?fn) (contains ?ns ?fn) (adopted ?ns)
                 (not-join [?fn] (corresponds ?op ?fn))]})

  (law "a realized Operation's signature agrees with the code's"
    ;; The three laws above are about EXISTENCE — something claimed that is not there, something
    ;; there that was not claimed. This one is about AGREEMENT: the pairing holds, and the two
    ;; halves say different things about the same function. It is the law that catches the most
    ;; ordinary drift there is — a return type that changed and a spec that did not.
    ;;
    ;; SYMMETRIC, and deliberately so. A type on one side and nothing on the other is a finding
    ;; in both directions: the design declaring `:out` the code does not state is an unverified
    ;; claim, and the code stating one the design does not is an undeclared contract. Under
    ;; "every operation is typeable" an absent type is not modesty, it is a gap — `:any` and
    ;; `:nil` are the honest declarations for the cases that look untypeable.
    ;;
    ;; The comparison itself belongs to the DIALECT (`signature-differs`), which owns what a
    ;; function type is. It is POSITIONAL — a set of parameter types can see neither a reordering
    ;; nor an arity difference among same-typed params (`#{:any}` is `#{:any}` for one parameter
    ;; or three; `fukan.cli/findings` was exactly that and passed) — and it ignores param NAMES,
    ;; which are design documentation rather than contract: a spec written `[:catn …]` agrees
    ;; with an annotation written `[:cat …]`. MULTI-ARITY needs nothing here: a `[:function …]`
    ;; signature is one Schema like any other, and the dialect matches its arities by shape.
    ;;
    ;; ⚠ It also makes the MULTI-ARITY gap visible rather than quiet. A function whose arities
    ;; differ has no `:signature` spelling on the design side, so annotating its code without
    ;; being able to model it produces a finding with no fix in the vocabulary. That is the
    ;; modelling question surfacing, which is better than it hiding — but it is a real edge, and
    ;; the answer to it is a spelling for multi-arity, not an exemption here.
    {:scope     :global
     :key       :correspondence/signature-disagrees
     :offenders [?op ?m]
     ;; Each body leads with `corresponds`, and it is load-bearing rather than tidy: a var that
     ;; appears ONLY inside a negation is not range-restricted, and the engine rejects such a rule
     ;; (fail-closed, as an UNDECIDABLE law) rather than ranging it over the universe. The pairing
     ;; binds both ends — and scopes the whole comparison to operations that actually pair.
     :rules     [[(sig-mismatch ?op ?fn) (corresponds ?op ?fn)
                  (signature ?op ?s) (signature ?fn ?t) (signature-differs ?s ?t)]
                 [(sig-mismatch ?op ?fn) (corresponds ?op ?fn)
                  (signature ?op ?_s) (not-join [?fn] (signature ?fn ?t))]
                 [(sig-mismatch ?op ?fn) (corresponds ?op ?fn)
                  (signature ?fn ?_t) (not-join [?op] (signature ?op ?s))]]
     :where     [(is ?op Operation) (design ?op)
                 (sig-mismatch ?op ?fn)
                 (contains ?m ?op)]}))

;; Fn OWNS its public surface — the sub-sort onto which the design↔fact carrier is right-total (the codomain
;; restriction `[Fn :public]`). A public Fn is an extracted function that is none of private (`defn-`) /
;; `^:export` / `^:test-support`. The codomain decides which of its instances count, rather than the
;; correspondence reaching into Fn's raw `:val/*` triples from the design side. This is the SAME
;; public/private line the delegates roll-up quotients over as interior — drawn once, here.
(defrelation :public
  "Fn's public surface: an extracted function that is not private, not ^:export, not ^:test-support."
  [?x]
  [(is ?x Fn)
   (not [?x :val/private true]) (not [?x :val/export true]) (not [?x :val/test-support true])])

;; ── the correspondence: the ENTIRE Operation ↔ Fn bridge ─────────────────────
;; Pairing = same name inside corresponding containers (pure identity logic; publicness is
;; POLICY — a future law — not match logic: an op realized by a private fn PAIRS, and
;; realized-but-private is that law's precise finding). Entries are pure code-graph paths:
;; identity = the same-named atom; delegation = a call reaching through non-public interior;
;; performing = every effect the code reaches. Coverage (unrealized/unaccounted/ambiguous)
;; is a READING of the pairing join — `(drift)` reports it; no law fires until authored.
(s/correspond [Operation ?op Fn ?fn]
  [(named ?op ?n) (named ?fn ?n)
   (contains ?m ?op) (contains ?ns ?fn)
   (corresponds ?m ?ns)]
  {;; The signature has NO realizing code-graph path, and that is not a shrug. A realization
   ;; entry says "this design edge is realized by that path between the two code witnesses", and
   ;; `corresponds` on a `^:value` node is identity — so an entry here would hold only when the
   ;; two strata wrote the malli form byte-for-byte alike, and a design that names its parameters
   ;; against an annotation that does not would read as unrealized. Signature agreement is a
   ;; CONSTRAINT, not a definitional path: the `signature-disagrees` law above carries it,
   ;; through the dialect's `signature-differs`, which compares positions and ignores names.
   :signature nil
   :performs  [:cat [:* :calls] :performs]
   :delegates [:cat :calls [:* [:cat [:not public] :calls]]]})

(def ^:private schema-tag
  "The type dialect's ^:value structure tag — the fact-side fragment builds its :in/:out
   Schema subgraphs through it (via `s/value-literal->iv`, the one value-construction path)."
  :fukan.common.typing.malli/Schema)

(def ^:private effect-tag
  "The Effect value tag, used through the same canonical value-construction path as Schema."
  :fukan.common.vocab.code.effect/Effect)

(def fn-defining
  "clj-kondo `:defined-by` values that denote a computation unit.
   `defn`/`defn-` are functions; `defmulti` is a POLYMORPHIC operation (a dispatch fn with a
   uniform signature its methods implement) — a concrete surface, not a split-ownership
   plug-point. `def`, `defmacro`, etc. stay excluded. So does `defmethod`, for a different reason:
   not that it is uninteresting, but that it is not a SURFACE — nobody calls it by name — so it
   extracts as a sort of its OWN (`fukan.common.extraction.clojure.method/Method`), supplying a
   unit rather than defining one."
  #{'clojure.core/defn 'clojure.core/defn- 'clojure.core/defmulti
    ;; `malli.experimental/defn` — a function whose signature is written INLINE (`x :- T`).
    ;; clj-kondo reports it only when told what it is like, and then under the name it was
    ;; likened to: `schema.core/defn`, in the configuration malli itself ships and in the one
    ;; the extractor passes. Until 2026-11-19 neither name was here, so every such function
    ;; was absent from the model — 1,300 of them on the first codebase measured.
    'malli.experimental/defn 'schema.core/defn})

(defn- arity-signature
  "One arity of an inline-annotated function as a malli arrow: `params` is its parameter vector,
   `out` its result annotation (nil for none). `x :- T` is `T`, a bare `x` is `:any`; after `&`,
   the annotation is already the repetition (`& xs :- [:* T]`), and a bare rest is `[:* :any]`."
  [params out]
  (loop [[p & more] (seq params), rest? false, ins []]
    (cond
      (nil? p) [:=> (into [:cat] ins) (if (nil? out) :any out)]
      (= '& p) (recur more true ins)
      (= :- (first more)) (recur (drop 2 more) rest? (conj ins (second more)))
      :else (recur more rest? (conj ins (if rest? [:* :any] :any))))))

(defn inline-signature
  "The signature a `malli.experimental/defn` form writes inline, as the malli function type the
   same function would carry on `:malli/schema` — an arrow, or `[:function …]` for several
   arities — or nil when the form annotates NOTHING. An unannotated function has no signature;
   one annotating any part has all of it, the rest being `:any`, which is what the macro itself
   takes an absent annotation to mean."
  [form]
  (let [skip    (fn [xs] (drop-while #(or (string? %) (map? %)) xs))
        more    (skip (drop 2 form))
        [out more] (if (= :- (first more)) [(second more) (skip (drop 2 more))] [nil more])
        arities (if (vector? (first more))
                  [[(first more) out]]
                  (for [a more :when (and (seq? a) (vector? (first a)))]
                    [(first a) (when (= :- (second a)) (nth a 2 nil))]))
        annotated? (or (some? out)
                       (some (fn [[params o]] (or (some? o) (some #{:-} params))) arities))]
    (when (and annotated? (seq arities))
      (let [arrows (mapv (fn [[params o]] (arity-signature params o)) arities)]
        (if (= 1 (count arrows)) (first arrows) (into [:function] arrows))))))

(defn keyword-clauses
  "The `:draws`, `:passes` and `:rows` clauses for what one definition does with keywords
   (`fukan.common.extraction.clojure.keywords/readings`)."
  [readings]
  (let [kw    #(s/value-literal->iv keyword-tag %)
        draws (distinct (keep :draws readings))
        passes (distinct (map (juxt :to :passes) (filter :passes readings)))
        rows  (filter :keyed readings)]
    (cond-> []
      (seq draws)  (conj {:rk :draws :card :many :targets (mapv kw draws)})
      (seq passes) (conj {:rk :passes :card :many :targets (mapv (comp sub/->Ref first) passes) :labels (mapv second passes)})
      (seq rows)   (conj {:rk :rows :card :many
                          :targets (mapv (fn [{:keys [under keyed beside]}]
                                           (sub/->InstanceValue ::Row under nil {:val/under under}
                                                                [{:rk :keyed :card :one :targets [(sub/->Ref keyed)]}
                                                                 {:rk :beside :card :many
                                                                  :targets (mapv (comp kw second) beside)
                                                                  :labels (mapv first beside)}]
                                                                false))
                                         rows)}))))

(defn extract-operation
  "Build an extracted `Fn` InstanceValue (the fact twin of a design Operation) from a clj-kondo
   var-definition `v`, the set of effect keywords `effs` directly attributed to it, and `call-ids` — the
   natural-key ids of the functions it calls (a `:calls` clause of `substrate/Ref`s, resolved by the
   assembler like an authored ref); `used-ids` name the private ones it reaches through a value
   (`:uses`, the same way). When `v` carries a `:malli/schema` function-type, the signature is
   DECOMPOSED into `:in`/`:out` Schema subgraphs (symmetric with the design side), built through the type
   dialect via `s/value-literal->iv` — the queryable form the adherence comparator reads. The function's
   own natural-key id (`\"ns/op\"`) is the root id the caller assigns.

   `refer-ids` are those of the definitions it names that are no functions (`:refers`, the same way).
   What it `:takes` is read from the parameter vectors clj-kondo reports; `keyword-readings` are what
   its form does with keywords (`keyword-clauses`).

   `inline-sig` is the signature the function's own FORM writes inline (`inline-signature`), for a
   definition clj-kondo's metadata cannot carry one for. An explicit `:malli/schema` wins."
  [v effs call-ids used-ids refer-ids keyword-readings inline-sig]
  (let [sig     (or (:malli/schema (:meta v)) inline-sig)
        ;; `:=>` (or malli's flat `:->`) is one arity, `:function` several — all are function
        ;; types and all are stored whole. Anything else on `:malli/schema` (a project
        ;; annotating a non-function value) is not a signature and is left alone.
        fn-sig? (and (vector? sig) (#{:=> :-> :function} (first sig)))
        ;; An annotation is an EXPRESSION, and a static read sees only the ones that are data:
        ;; `(mu/dissoc Claim :held)` is a schema to malli and a list to this reader. The
        ;; dialect reads all of malli that is WRITTEN — every schema type, with its properties
        ;; — and refuses what is computed. Such a signature is not stored — a guessed one would
        ;; be compared against the design as if it were what the code says — and the function
        ;; is MARKED, so what could not be read is a fact, not an absence.
        sig-iv  (when fn-sig?
                  (try (s/value-literal->iv schema-tag sig)
                       (catch clojure.lang.ExceptionInfo _ nil)))
        unread? (and fn-sig? (nil? sig-iv))
        params  (parameters (keep read-parameters (:arglist-strs v)))
        fn-sig? (some? sig-iv)]
    (sub/->InstanceValue ::Fn (str (:name v)) nil
                         (cond-> {:val/private (boolean (:private v))}
                           unread?                   (assoc :val/signature-unread true)
                           (:export (:meta v))       (assoc :val/export true)
                           (:test-support (:meta v)) (assoc :val/test-support true)
                           (:observational (:meta v)) (assoc :val/observational true))
                         (cond-> (keyword-clauses keyword-readings)
                           (seq effs)     (conj {:rk :performs :card :many
                                                 :targets (mapv #(s/value-literal->iv effect-tag %)
                                                                (sort effs))})
                           fn-sig?        (conj {:rk :signature :card :optional
                                                 :targets [sig-iv]})
                           (seq call-ids) (conj {:rk :calls :card :many
                                                 :targets (mapv sub/->Ref call-ids)})
                           (seq used-ids) (conj {:rk :uses :card :many
                                                 :targets (mapv sub/->Ref used-ids)})
                           (seq params) (conj (parameter-clause params))
                           (seq refer-ids) (conj {:rk :refers :card :many
                                                  :targets (mapv sub/->Ref refer-ids)}))
                         false)))

;; ── the FACT vocabulary: what a namespace defines that is no function ─────────
;; Here rather than in a file of its own because it and `Fn` name each other: a function reads a
;; value, and a value holds functions.
(defstructure Def
  "A var a namespace defines that is no function: a `def` or `defonce`, a schema, a table of
   handlers, a protocol, a record. It realizes nothing the design declares, so it corresponds to
   nothing and no law asks for its Operation. What it adds is the part of the code graph that is not
   a call: state held in a var is reached by naming it, and a function put in a table is reached
   through the table.

   `:refers` names what its own form does, functions among them. Like `Fn`'s it is in no digest: the
   text is its namespace's own, which the namespace's `:digest/source` covers. `:draws`, `:passes` and
   `:rows` are a `Fn`'s: a function made by a call, `(def handler (wrap (fn [request] …)))`, is a
   definition, and what the function inside it does is the definition's."
  {:refers [:* {:digest false} Def Fn]
   :draws  [:* {:digest false} Keyword]
   :passes [:* {:digest false} Fn]
   :rows   [:* {:digest false} Row]})

(defstructure Row
  "A map the code writes with a function or another definition of the project under a key, and keywords
   under others: a row of a table of handlers, the data of a route, a map of options. Whoever reads the
   map calls the one by what the others say, so what they say is a fact about it that no call shows.

   `:beside` is each of those keywords, labelled with the key it stands under and in the order written.
   Where a key holds a map with the key `:under` too, it is what that map has there:
   `{:load f :takes {:load [:a]}}` says `:a` of `f`."
  {:under  :string                      ; the key it is held under
   :keyed  [{} Fn Def]                  ; what is held
   :beside [:* Keyword]})

(defrelation :reaches
  "?a gets to ?b by calls and by what the code between them names: a call, a value read, a function
   held in a value. Every body steps along stored edges from what already gets to ?b, so a query that
   binds ?b derives only that; left open at both ends it is the closure of the whole graph."
  [?a ?b]
  [(calls ?a ?b)]
  [(refers ?a ?b)]
  [(reaches ?m ?b) (calls ?a ?m)]
  [(reaches ?m ?b) (refers ?a ?m)])

(defn extract-definition
  "Build an extracted `Def` InstanceValue from a clj-kondo var-definition `v` that defines no
   function, `refer-ids`, the natural-key ids of the functions and definitions its form names, and
   `keyword-readings`, what that form does with keywords (`keyword-clauses`)."
  [v refer-ids keyword-readings]
  (sub/->InstanceValue ::Def (str (:name v)) nil nil
                       (cond-> (keyword-clauses keyword-readings)
                         (seq refer-ids) (conj {:rk :refers :card :many
                                                :targets (mapv sub/->Ref refer-ids)}))
                       false))
