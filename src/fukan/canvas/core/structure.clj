(ns fukan.canvas.core.structure
  "The lean-kernel structure primitive — the heart of the kernel.

   `defstructure` fuses composition, authoring grammar, and constraint into one
   form, on the insight that *a slot is a relation with a law*: one slot declaration
   yields composition (a Relation), authoring grammar (an instantiation clause), and
   a datalog constraint at once. The structure substrate IS the model — no separate
   model-map, no privileged kinds.

   A structure instance is a Node tagged `:structure/of <Tag>`. Slots are declared as
   one map of `rel → type-expr`, cardinality as a quantifier (bare = one, `:?` optional,
   `:*` zero+, `:+` one+ — both ordered — `:set` unordered). A slot whose target
   is another structure reifies a Relation (`:rel/from` → `:rel/to`, `:rel/kind`,
   optional `:rel/label` from an authored `[label target]` clause, `:rel/order` for
   sequence slots) so every cross-reference stays queryable; a slot whose target is a
   scalar stores a leaf — written `:val/<slot>`, meaning the slot of the structure that declares
   it (`fukan.canvas.core.attribute`) — with an auto-generated type-check law — a
   vector target (`[:enum \"a\" \"b\"]`, `[:int {:min 1}]`) is a REFINED scalar whose
   law checks values through the registered type dialect (the core stores the type
   form verbatim and never interprets it). `check`
   runs every structure's laws (slot-cardinality laws + free `law`s, recursive
   datalog rules supported) over a db, injecting the vocab-derived rules so laws read
   at domain altitude. The schema is minimal and classification-free."
  (:require [clojure.string :as str]
            [clojure.walk :as walk]
            [fukan.canvas.core.attribute :as attribute]
            [fukan.canvas.core.declared :as declared]
            [fukan.canvas.core.rules :as rules]
            ;; the node substrate this grammar sits on (the InstanceValue the macro emits,
            ;; node identity, the empty db) lives one layer down
            [fukan.canvas.core.substrate :as sub :refer [->InstanceValue]]
            ;; the language a law's and a rule's clauses are written in: the one place a clause is read
            [lexicon.condition :as condition]))

;; ── value-slot classification ─────────────────────────────────────────────────
;; A slot is a VALUE slot when its target is a TYPE FORM — a scalar keyword or a
;; refined vector — owned by the type dialect. Classification is purely SYNTACTIC,
;; set at parse time (`:type-form?`). The kernel knows no specific scalar types:
;; every value-slot check is routed through the dialect's `value-valid?`.

(defn ^{:malli/schema [:=> [:cat :any] :boolean]}
  scalar-slot?
  "True when a slot is a VALUE slot (its target is a type form — a scalar keyword or a
   refined vector — owned by the type dialect), as opposed to a structure-ref slot.
   Purely syntactic: set at parse time (`:type-form?`); the kernel knows no specific types."
  [slot]
  (boolean (:type-form? slot)))

;; ── structure registry (vocabulary as data: slots + laws, no family/payload) ──

(defonce ^{:private true :fukan/state "the structure registry — the vocabulary itself, the input every vocabulary-scope cache keys on"} structures
  ;; tag → `{:declared … :read …}`: the Lexicon shape of a sort or query of a relation, and the
  ;; definition read from it once, which nothing else writes.
  (atom {}))

(defn ^:export ^{:malli/schema [:=> [:cat :any] :any]}
  authored-slots
  "The slots a declaration WROTE — its own, without those it inherits by refining a genus. `:slots`
   carries the EFFECTIVE set (inherited then own), which is what lowering, law generation and
   instantiation need to be complete; the print-dual needs this one, so that rendering a species
   yields the declaration somebody wrote rather than that declaration with its genus's slots
   spliced in — a form that would no longer be the form it renders.

   Falls back to `:slots` for an sdef built by hand (a relation element, a test fixture): it
   inherits nothing, so the two sets cannot differ."
  [sdef]
  (or (:authored-slots sdef) (:slots sdef)))

(defn- with-ancestry
  "`sdef` as read from its own shape, completed by its genera in `held`: their slots before its own,
   root-most first, so that a species is constrained by everything it is, and a statement sort's
   species is one too and what evaluates a genus's slot evaluates it in a species. The walk stops at a genus that is not registered, or that reaches back to
   where it began, and hands that one along as `:broken`. A definition of a value with one slot, a
   scalar, and no reader named is a LITERAL ATOM: a bare scalar fills the slot, verbatim."
  [held {:keys [tag sub reader value?] :as sdef}]
  (let [[slots statement? passes broken]
        (loop [g sub, seen #{tag}, slots (:slots sdef), statement? (:statement? sdef), passes (:passes sdef)]
          (let [genus (when-not (seen g) (:read (get held g)))]
            (cond (nil? g)     [slots statement? passes nil]
                  (nil? genus) [slots statement? passes g]
                  :else (recur (:sub genus) (conj seen g)
                               (into (vec (authored-slots genus)) slots)
                               (or statement? (:statement? genus))
                               (into (vec (:passes genus)) passes)))))
        [slot & more] slots
        atom? (and value? (nil? reader) slot (empty? more) (scalar-slot? slot))]
    (cond-> (assoc sdef :slots slots)
      statement? (assoc :statement? true)
      (seq passes) (assoc :passes passes)
      broken     (assoc :broken broken)
      atom?      (assoc :literal-atom? true
                        :reader (fn [literal] [(list (symbol (name (:rel slot))) literal)])))))

(defn- effective
  "What entry `e` of registry `held` declares, as the kernel reads it. Asked of the genera as they
   stand, since one may have been declared again since."
  [held {:keys [read]}]
  (if (:sub read) (with-ancestry held read) read))

(defn ^{:malli/schema [:=> [:cat] [:vector :any]]}
  all-structures [] (let [held @structures] (map #(effective held %) (vals held))))
(defn ^{:malli/schema [:=> [:cat :keyword] :any]}
  structure-by-tag [tag] (let [held @structures] (some->> (get held tag) (effective held))))
(defn ^{:malli/schema [:=> [:cat :keyword] :any]}
  declaration-of
  "The Lexicon declaration registered under `tag`, a sort's shape or a relation's query, as data: the
   one thing `structure-by-tag` is read from."
  [tag] (:declared (get @structures tag)))

;; ── the vocabulary generation ────────────────────────────────────────────────
;; `vocab-rules` is a pure function of the two registries below, and an engine that compiles it
;; needs a cheap way to ask whether its compiled form is still current. Comparing the rule set
;; itself would cost as much as re-deriving it, so registration stamps a counter instead.

(defonce ^{:private true :fukan/state "the vocabulary generation — what the vocabulary scope keys on"} generation (atom 0))

(defn ^{:malli/schema [:=> [:cat] :int]}
  vocabulary-generation
  "A counter bumped by every registration that can change `vocab-rules` — the cache key under
   which an engine may hold a COMPILED rule index. Equal generations mean the same vocabulary, so
   the compiled form still answers; it says nothing about the MODEL, which changes without
   touching a registry."
  []
  @generation)

(defn- check-law-keys!
  "Refuse `sdef` unless every law it declares carries a keyword `:key` that no other law holds —
   neither another of its own nor one a different registered structure declares. A law's identity
   is its key — the reflected Law's id is `<structure id>#law/<key>` — so adding, removing or
   reordering a structure's laws renames none of them, and a reader that traces or cites a law
   keeps its id. The key is also how a worklist reader addresses a law (`fukan.cozo.law/violations-of`)
   across the whole registry, so one key names one law anywhere. Re-registering the same tag (a
   REPL reload) replaces its laws, so its own earlier keys are no conflict."
  [sdef]
  (doseq [law (:laws sdef)]
    (when-not (keyword? (:key law))
      (throw (ex-info (str "law " (pr-str (:desc law)) " on " (:tag sdef) " needs a keyword :key — "
                           "a law is identified by its key, e.g. (law \"desc\" {:key :my/law-name "
                           ":offenders [?x] :where […]}) or (law \"desc\" (has :r) {:key :my/law-name})")
                      {:structure (:tag sdef) :law (:desc law) :key (:key law)}))))
  (doseq [[k ls] (group-by :key (:laws sdef)) :when (> (count ls) 1)]
    (throw (ex-info (str (:tag sdef) " declares " (count ls) " laws keyed " k " — a law is "
                         "identified by its key, so each key names one law: "
                         (str/join ", " (map (comp pr-str :desc) ls)))
                    {:structure (:tag sdef) :key k :laws (mapv :desc ls)})))
  (let [held (into {} (for [[tag {:keys [read]}] @structures :when (not= tag (:tag sdef))
                            law (:laws read)]
                        [(:key law) [tag (:desc law)]]))]
    (doseq [law (:laws sdef)]
      (when-let [[tag desc] (held (:key law))]
        (throw (ex-info (str "law " (pr-str (:desc law)) " on " (:tag sdef) " is keyed " (:key law)
                             ", which " tag "'s law " (pr-str desc) " already holds — a key names "
                             "one law across every structure, so give one of them another")
                        {:structure (:tag sdef) :key (:key law) :held-by tag}))))))

(defn ^:export register-structure!
  "Register `declaration`, a sort's Lexicon shape or a relation's query, beside the definition read
   from it, which is what every reader is given. A structure's tag is QUALIFIED (identity =
   defining ns + name), so structures sharing a short name coexist. A RELATION element's tag is
   UNQUALIFIED — its datalog rule name is global — so its NAME is global presentation identity: re-declaring the same relation
   tag from a DIFFERENT namespace would silently replace the first declaration (the registry keys
   by tag) and every law over the name would read only the survivor. That collision THROWS here,
   at declaration — the registry is the only place the first declaration still exists to compare
   against. Same-namespace re-registration (a REPL reload) replaces as before."
  [declaration]
  (let [{:keys [tag] :as sdef} (declared/read-declaration declaration)]
    (check-law-keys! sdef)
    (when-not (namespace tag)
      (when-let [prior (:read (get @structures tag))]
        (when (not= (:ns prior) (:ns sdef))
          (throw (ex-info (str "relation " (:tag sdef) " is already declared by " (:ns prior)
                               " — a relation's rule name is global, so a re-declaration by "
                               (:ns sdef) " would silently shadow it. Rename one of the two.")
                          {:tag (:tag sdef) :declared-by (:ns prior) :redeclared-by (:ns sdef)})))))
    (swap! structures assoc tag
           {:declared declaration :read (if (:sub sdef) sdef (with-ancestry {} sdef))})
    (let [{:keys [statement? slots]} (structure-by-tag tag)]
      (swap! sub/statement-sorts (if statement? conj disj) tag)
      (swap! sub/undigested-slots
             (fn [held] (into (into #{} (remove #(= tag (first %))) held)
                              (for [slot slots :when (false? (:digest slot))] [tag (:rel slot)]))))
      (swap! generation inc)
      tag)))

(defn- stored-membership?
  "True when `sdef`'s instances carry its tag themselves (a `:structure/of` triple), as against a
   sort whose members are DERIVED by a rule. Only a stored-membership sort has instances of its
   own, so only it can be pinned by a triple, interned as a constructor, or own a generated law."
  [sdef]
  (not (or (:eq sdef) (:relation-coproduct sdef) (:derived-rule sdef))))

(defn- species-of
  "Every registered sort that directly names `tag` as its genus."
  [tag]
  (into #{} (comp (map :read) (filter #(= tag (:sub %))) (map :tag)) (vals @structures)))

(defn- genus?
  "True when some registered sort names `tag` as its genus. A genus cannot be pinned by a triple: a species'
   instance carries the species' tag and nothing else, so genus membership is answered by a RULE —
   which is also why a genus emits a precise kind rule and a plain sort does not need one."
  [tag]
  (boolean (seq (species-of tag))))

(defn- stored-tags-under
  "Every tag a member of `tag` may CARRY: `tag` itself when its own membership is stored, plus the
   same over every sort refining it, transitively. The set a derived refinement is confined to —
   terminating because a refinement cycle is refused where the chain is walked."
  [tag]
  (let [sd (structure-by-tag tag)]
    (into (if (and sd (stored-membership? sd)) #{tag} #{})
          (mapcat stored-tags-under)
          (species-of tag))))

;; ── rule names + how a sort is pinned ────────────────────────────────────────
;; Where a sort's membership becomes a datalog clause. One fold, one precise rule name, one answer
;; to what pins a sort — asked by the query compiler, the law engine and the generated target
;; checks alike, so a query and a law never disagree about what a sort's instances are.

(defn ^{:malli/schema [:=> [:cat :any] :string]}
  rule-name
  "A datalog rule head/call symbol → its identifier spelling: every non-alphanumeric character
   folded to `_`, over the WHOLE symbol — `module-depends` → `module_depends`,
   `fukan.common.vocab.code.operation/Operation` → `fukan_common_vocab_code_operation_Operation`.

   The fold lives with the algebra that mints the names rather than with the engine that prefixes
   them, because it is not injective — `Foo-Bar` and `Foo.Bar` land on one name — and the registry
   has to refuse a collision over the SAME fold the engine will apply
   (`validate-distinct-rule-names!`). Two folds could disagree, and the one that lost would union
   two sorts' bodies under a name that promises precision."
  [sym]
  (str/replace (str sym) #"[^A-Za-z0-9]" "_"))

(defn- sort-rule-sym
  "The NS-PRECISE kind-rule symbol for sort `tag` — the qualified tag spelled as one symbol, so it
   folds (`rule-name`) to an identifier no other namespace's same-named sort can answer to.
   The short-name rule stands beside it and keeps meaning the union it always meant."
  [tag]
  (when-not (namespace tag)
    (throw (ex-info (str "sort-rule-sym: " tag " is not a sort tag (a sort's tag is qualified by its"
                         " defining namespace; a relation element's rule name is global)")
                    {:tag tag})))
  (symbol (namespace tag) (name tag)))

(defn ^{:malli/schema [:=> [:cat :keyword :any] :any]}
  pin-clause
  "The datalog clause binding `v` to the instances of sort `tag` — the ONE answer to how a sort is
   pinned, which the query compiler's `(is …)` lowering and the law engine's scope clause ASK
   rather than each rebuilding the branch from the sdef.

   A stored-membership sort with no species pins by TRIPLE: every one of its instances carries the
   tag, so the triple is both precise and cheaper than a rule. A GENUS cannot — a species' instance
   carries the species' tag and nothing else — and neither can a sort whose membership is derived,
   so both pin by the NS-PRECISE kind-rule call. Never by the short-name rule, which unions across
   namespaces and would answer with another namespace's same-named sort.

   TOTAL: a tag nothing is registered under also pins by triple, which is the right answer for it —
   nothing derives such a tag and no sort names it as a genus, so the nodes carrying it are all there are.
   Whether the caller should have a registered sort in hand is the CALLER's precondition, checked
   where there is context to say what went wrong: `(is …)` names the clause, the law engine names
   the law it would otherwise evaluate vacuously."
  [tag v]
  (let [sdef (structure-by-tag tag)]
    (if (and (or (nil? sdef) (stored-membership? sdef)) (not (genus? tag)))
      [v :structure/of tag]
      (list (sort-rule-sym tag) v))))

;; ── instantiation (the interpreter: instance → Node + reified slot Relations) ─

(defn- slot-for
  "The slot descriptor for `rel` on `sdef`'s structure. An extracted instance's fact-side slots
   (`:calls`/`:private`/…) are now its OWN defstructure's slots — the codomain (`Fn`/`Ns`) is a real
   structure — so this reads `sdef` directly; no external graft to fold in."
  [sdef rel]
  (first (filter #(= rel (:rel %)) (:slots sdef))))

(defn- sdef-syntax
  "The optional inline `(syntax …)` elaborator for `sdef`. The slots map remains the canonical
   instance form; a syntax hook is vocabulary-local sugar which must return that map."
  [sdef] (:syntax sdef))

;; ── value authoring ──────────────────────────────────────────────────────────

(defn- unquote-lit [v] (if (and (seq? v) (= 'quote (first v))) (second v) v))

;; ── authoring clause composition ─────────────────────────────────────────────

(defn- dvar? [x] (and (symbol? x) (str/starts-with? (name x) "?")))

(defn- and-disjunct [clauses]
  (case (count clauses)
    0 (throw (ex-info "path expansion produced an empty disjunct" {}))
    1 (first clauses)
    (apply list 'and clauses)))

(defn- zero-admitting?
  "True when the expression `E` can match the EMPTY path (zero hops) — a bare `[:* r]`/`[:? r]`,
   or a `:cat`/`:alt` whose parts all/any can. A zero-admitting `[:alt …]` BRANCH has no inline
   lowering (its zero case would be an `=`-unification an or-join branch cannot host)."
  [e]
  (cond
    (or (keyword? e) (symbol? e)) false
    (and (vector? e) (seq e))
    (case (first e)
      (:* :?) true
      :+      false
      :not    true
      :inv    false
      :cat    (every? zero-admitting? (rest e))
      :alt    (boolean (some zero-admitting? (rest e)))
      false)
    :else false))

(declare path-steps)

(defn- path-steps*
  "One expression → its step list, or throw naming the whole `expr` (the caller's context)."
  [e expr]
  (cond
    (or (keyword? e) (symbol? e)) [[(symbol (name e)) :one]]
    (and (vector? e) (seq e))
    (let [[op & args] e]
      (case op
        :cat       (vec (mapcat #(path-steps* % expr) args))
        :alt       [[:alt (vec args)]]
        (:+ :* :?) (let [[inner] args]
                     (when-not (or (keyword? inner) (symbol? inner))
                       (throw (ex-info (str "path: " op " over a compound expression needs a NAMED "
                                            "defrelation (its recursion lives with the relation): "
                                            (pr-str expr)) {:expr expr})))
                     [[(symbol (name inner)) ({:+ :one+, :* :zero+, :? :zero-one} op)]])
        :not       (let [[pred] args]
                     (when-not (or (keyword? pred) (symbol? pred))
                       (throw (ex-info (str "path: [:not pred] takes a unary relation/predicate name: "
                                            (pr-str e)) {:expr expr})))
                     [[:not (symbol (name pred))]])
        :inv       (let [[inner] args]
                     (when-not (or (keyword? inner) (symbol? inner))
                       (throw (ex-info (str "path: [:inv r] inverts a relation ATOM only — name a compound "
                                            "as a defrelation first: " (pr-str e)) {:expr expr})))
                     [[(symbol (name inner)) :one :inv]])
        (throw (ex-info (str "path: " (pr-str e) " is not a regular-relation expression — an atom, "
                             "[:cat …], [:alt …], or [:+ r]/[:* r]/[:? r]"
                             (when (keyword? op)
                               (str " (the suffix segments [:r :s* :t+] are retired — spell the AST:"
                                    " [:calls* :performs] is [:cat [:* :calls] :performs])")))
                        {:expr expr}))))
    :else (throw (ex-info (str "path: unreadable expression " (pr-str e)) {:expr expr}))))

(defn- path-steps
  "Normalize a regular-relation expression `E` — the ONE path language, the malli-regex AST also
   used by correspondence relation maps and inclusion elements (an atom, `:cat`, `:alt`,
   `:+`/`:*`/`:?` over atoms) — into the linear STEP list the clause compiler walks: `[rule quant]`
   (quant one of `:one`/`:one+`/`:zero+`/`:zero-one`) or `[:alt [E …]]` for a branch step. Closure
   over a compound expression has no inline lowering — that recursion is a NAMED `defrelation`."
  [expr]
  (path-steps* expr expr))

(declare path-clauses*)

(defn- path-hop-or-skip
  "The or-join for a zero-admitting step: { skip: the rest of the path straight from `from`,
   hop: `hop-rule` (the closure `r+` for `[:* r]`, one `r` edge for `[:? r]`) then the rest from
   its target }. The rest is FUSED into both branches, so the skip case never needs a bare
   `=`-unification against an unbound fresh var."
  [from hop-rule rest-steps to fresh]
  (let [mid (fresh)
        join-vars (vec (distinct (filter dvar? [from to])))
        zero (path-clauses* from rest-steps to fresh)
        plus (cons (list hop-rule from mid)
                   (path-clauses* mid rest-steps to fresh))]
    (list 'or-join join-vars (and-disjunct zero) (and-disjunct plus))))

(defn- path-clauses*
  "Compile a step list into datalog clauses. `[:* r]` means zero or more hops, so
   `[:cat [:* :calls] :performs]` expands to direct `:performs` OR `calls+` followed by
   `:performs`; an `[:alt …]` step is an or-join whose every branch positively binds its target.
   A `[:not pred]` step is zero-width — it filters the CURRENT position and does not advance,
   so it may not be the final step (nothing would bind `to`). An `:inv` marker on a `:one` hop
   reverses the rule's argument order (an inverse traversal of the relation)."
  [from steps to fresh]
  (if (empty? steps)
    [(list '= from to)]
    (let [[step & more*] steps
          more   (seq more*)
          final? (nil? more)
          target (if final? to (fresh))]
      (if (= :not (first step))
        (if final?
          (throw (ex-info "path: [:not pred] cannot end a path — it filters a position, it doesn't bind one"
                          {:step step}))
          (cons (list 'not (list (second step) from))
                (path-clauses* from more to fresh)))
        (if (= :alt (first step))
          (let [alts (second step)]
            (doseq [e alts]
              (when (zero-admitting? e)
                (throw (ex-info (str "path: an [:alt …] branch must make at least one hop — "
                                     (pr-str e) " admits the empty path; name that relation "
                                     "(defrelation) or restructure the alternative") {:branch e}))))
            (cons (apply list 'or-join (vec (distinct (filter dvar? [from target])))
                         (map #(and-disjunct (path-clauses* from (path-steps %) target fresh)) alts))
                  (when-not final? (path-clauses* target more to fresh))))
          (let [[rule q inv?] step]
            (case q
              :one
              (cons (list rule (if inv? target from) (if inv? from target))
                    (when-not final? (path-clauses* target more to fresh)))

              :one+
              (cons (list (symbol (str (name rule) "+")) from target)
                    (when-not final? (path-clauses* target more to fresh)))

              :zero+
              [(path-hop-or-skip from (symbol (str (name rule) "+")) more to fresh)]

              :zero-one
              [(path-hop-or-skip from rule more to fresh)])))))))

(defn ^:export expand-clauses
  "Expand authoring-layer composition clauses into ordinary datalog clauses.

   Supported forms:
     `(path ?from E ?to)` — relational composition over the ONE regular-relation expression
     language (the same E a correspondence relation map and an inclusion element state): an atom
     `:calls`, `[:cat E …]`, `[:alt E …]`, `[:+ r]`/`[:* r]`/`[:? r]` over atoms. `:*` is
     zero-or-more (includes the zero-hop case), `:?` zero-or-one; both fuse the path's remainder
     into their or-join. (The old suffix-segment vectors `[:r :s* :t+]` are retired.)

   Expansion is top-level only."
  [clauses]
  (vec
   (apply concat
          (map-indexed
           (fn [i clause]
             (if (and (seq? clause) (= 'path (first clause)))
               (let [[_ from expr to] clause]
                 (when-not (= 4 (count clause))
                   (throw (ex-info (str "path clause must be (path ?from E ?to): " (pr-str clause))
                                   {:clause clause})))
                 (let [counter (atom 0)
                       fresh (fn []
                               (symbol (str "?_path" i "_" (swap! counter inc))))]
                   (condition/made-from clause (path-clauses* from (path-steps expr) to fresh))))
               [clause]))
           clauses))))

(defn ^{:malli/schema [:=> [:cat :any] [:set :string]]}
  expression-relations
  "The names of the relations the regular-relation expression `expr` is made of (`path-steps`)."
  [expr]
  (cond (or (keyword? expr) (symbol? expr)) #{(name expr)}
        (vector? expr)                      (into #{} (mapcat expression-relations) (rest expr))
        :else                               #{}))

(defn ^{:malli/schema [:=> [:cat :any] [:set :string]]}
  relations-named
  "The names of the relations `clauses` read, those inside another clause too: what they call, a closure
   `r+` as the relation it closes, what a `path` expression is made of, and a slot, whether its
   attribute is read or its edges (`[?r :rel/kind slot]`)."
  [clauses]
  (let [{:keys [attributes calls]} (condition/words clauses)]
    (into (into #{} (comp (map name) (map #(str/replace % #"(?<=.)\+$" ""))) (concat attributes (disj (set calls) 'path)))
          (mapcat (fn [c]
                    (case (condition/form c)
                      :call    (when (= 'path (first c)) (expression-relations (nth c 2)))
                      :pattern (when (and (= :rel/kind (nth c 1)) (keyword? (nth c 2))) [(name (nth c 2))])
                      nil)))
          (condition/every-clause clauses))))

(defn- path-lowerable?
  "True when `E` lowers inline through the `path` clause, safe wherever the law binds its
   endpoints: an atom; `:cat` of lowerables; `:+`/`:*`/`:?` over atoms; `:alt` whose every branch
   is lowerable AND makes at least one hop (a zero-admitting branch would need `=`-unification an
   or-join branch cannot host). Beyond this — closure over a compound — the expression is a NAMED
   derived relation instead."
  [expr]
  (cond
    (or (keyword? expr) (symbol? expr)) true
    (and (vector? expr) (seq expr))
    (case (first expr)
      :cat       (every? path-lowerable? (rest expr))
      :alt       (every? #(and (path-lowerable? %) (not (zero-admitting? %))) (rest expr))
      (:+ :* :?) (keyword? (second expr))
      :not       (let [[pred] (rest expr)] (or (keyword? pred) (symbol? pred)))
      :inv       (let [[inner] (rest expr)] (or (keyword? inner) (symbol? inner)))
      false)
    :else false))

(defn- reach-clauses
  "The datalog clauses binding `from`→`to` over the fact expression `E` — a regular-relation term
   (an atom, `:cat`, `:+`/`:*` over atoms), lowered through the `path` builtin. A star-headed path
   folds into ONE `or-join` clause, but a plain `:cat` of atoms lowers to one clause PER HOP — the
   caller must splice all of them (taking only the first silently dropped every later hop). An `E`
   that needs its OWN recursion (the public call graph) is a NAMED fact relation — a `defrelation` —
   referenced here as an atom, so the complex definition lives with the relation, not inline in the
   correspondence."
  [expr from to]
  (when-not (path-lowerable? expr)
    (throw (ex-info (str "correspond: expression " (pr-str expr) " is not a regular-relation path — "
                         "name it a `defrelation` and reference it as an atom") {:expr expr})))
  (expand-clauses [(list 'path from expr to)]))

(defn- incl-rule-bodies
  "Lower an inclusion expression `E` to defining rule BODIES from `?a` to `?b` (a `:sup`/`:eq`
   relation element is DEFINED from E): an atom or path-lowerable expression → one body of its
   expanded clauses; `[:alt E …]` → one body per alternative. Beyond the regular fragment, the
   declaration must be DERIVED (head + body) instead — thrown eagerly, naming the element."
  [tag expr]
  (cond
    (and (vector? expr) (= :alt (first expr)))
    (vec (mapcat #(incl-rule-bodies tag %) (rest expr)))
    (path-lowerable? expr)
    [(expand-clauses [(list 'path '?a expr '?b)])]
    :else
    (throw (ex-info (str "defrelation " tag ": inclusion expression " (pr-str expr)
                         " is beyond the regular fragment — declare the relation DERIVED "
                         "(head + body) instead") {:tag tag :expr expr}))))

(defn- ref-arg->form
  "Code for one relation-slot target: a symbol → (var sym); an inline (Tag ...) form
   → left to evaluate (it yields an InstanceValue)."
  [arg]
  (if (symbol? arg) (list 'var arg) arg))

(defn- reader-literal?
  "True when `arg` is a data literal that a reader-slot should expand (rather than
   var-capture). A reader takes a native literal — a symbol (Shape `Foo`), a keyword
   (Effect `:io`), a number (Wrapped `5`), a string, a map (Shape record), or a vector
   (Shape `[X]`). The only non-literals are an inline `(Tag …)` constructor seq and a
   2-element symbol-headed `[label target]` form (parsed upstream as a labelled target)."
  [arg]
  (and (not (seq? arg))
       (not (and (vector? arg) (= 2 (count arg)) (symbol? (first arg))))))

(declare value-form)

(defn- reader-arg->form
  "Like `ref-arg->form` but for a reader-slot: a data literal (symbol/vector/map,
   NOT an inline `(Tag …)` seq) is expanded via the reader at macroexpansion time
   and the resulting clauses are built into an inline value-form; an inline seq
   form is left as-is (normal inline construction)."
  [target-tag reader-fn arg]
  (if (and (reader-literal? arg) (not (seq? arg)))
    ;; data literal → expand via reader → build value-form at macroexpansion time
    (value-form target-tag (reader-fn arg))
    ;; inline (Tag …) form → leave to normal evaluation
    (ref-arg->form arg)))

(defn- rel-map-form
  "Emits a form for a single relation-clause map.  `:targets` is a vector of
   *code forms* (e.g. `(var User)`) so they evaluate to vars / InstanceValues
   when the surrounding `->InstanceValue` call is evaluated.
   `labels` is a vector parallel to `:targets` (nil entries for unlabelled
   targets) — a `:labels` key is added only when some target is labelled, so a
   clause like `(takes [x Int] [y Str])` carries a per-target label."
  ([rk card targets]
   `{:rk ~rk :card ~card :targets [~@targets]})
  ([rk card targets labels]
   (if (some some? labels)
     `{:rk ~rk :card ~card :targets [~@targets] :labels [~@labels]}
     `{:rk ~rk :card ~card :targets [~@targets]})))

(defn- parse-clause-arg-forms
  "Given a clause's raw args and optionally the target structure's sdef (when it
   has a `:reader`), return `[labels target-forms]` where `target-forms` is a seq
   of code forms to splice into `:targets` and `labels` is a parallel vector (nil
   per unlabelled target). Each arg is one element — multi-slots are varargs, and
   for sequence slots the authoring order IS the order: a 2-element, symbol-headed
   vector `[label t]` contributes a labelled target; a bare arg an unlabelled one
   (so `(takes [x Int] [y Str])` carries per-target labels). (Malli forms are
   keyword-headed and bare Kind refs are symbols, so the label shape never misfires
   on a Schema `:of` element or a grammar `:rhs` symbol.)

   When `target-sdef` has a `:reader`, data literals are expanded via the reader
   (§2.1 reader-slot exception). In the clauses a READER emits, a `[label literal]` form
   extracts the label and reader-expands the target part; in what an AUTHOR wrote
   (`authored?`), the whole value is the reader's and no label is looked for."
  ([args] (parse-clause-arg-forms args nil false))
  ([args target-sdef] (parse-clause-arg-forms args target-sdef false))
  ([args target-sdef authored?]
   (let [reader     (when target-sdef (:reader target-sdef))
         arg->form  (if reader
                      (partial reader-arg->form (:tag target-sdef) reader)
                      ref-arg->form)
         parse-elem (fn [a]
                      (cond
                        ;; An AUTHORED value of a slot a reader reads belongs to the reader whole.
                        ;; The label shape is the kernel's own shorthand, and a dialect's forms
                        ;; need not avoid it: malli's `[int? {:min 1}]` is a 2-element,
                        ;; symbol-headed vector. A name on such a target is the reader's to give
                        ;; (the dialect's `[:catn [x T]]`), in the clauses it emits.
                        (and authored? reader)
                        {:label nil :target (if (seq? a)
                                              (ref-arg->form a)
                                              (value-form (:tag target-sdef) (reader a)))}

                        (and (vector? a) (= 2 (count a)) (symbol? (first a)))
                        {:label (str (first a)) :target (arg->form (second a))}

                        :else {:label nil :target (arg->form a)}))
         parsed     (mapv parse-elem args)]
     [(mapv :label parsed) (mapv :target parsed)])))

(defn- map-entry->clause
  "One slots-map entry `slot → value` → the internal clause form. The encoding is
   schema-driven — the slot's declared quantifier/payload disambiguates the value:

     :one/:optional    bare value         (k v)         a `[label target]` pair stays one element
     :many/:some/:set  vector of targets  (k v1 v2 …)   the bracket mirrors the quantifier
     payload slot      [value payload]    (k value payload)

   Every key must be a declared slot: if a value becomes a fact, its meaning comes from vocabulary."
  [tag sdef [k v]]
  (let [slot (slot-for sdef k)
        head (symbol (clojure.core/name k))]
    (when-not slot
      (throw (ex-info (str (clojure.core/name tag) ": `" (clojure.core/name k) "` is not a slot")
                      {:tag tag :rel k})))
    (cond
      (and (scalar-slot? slot) (:payload slot) (vector? v))
      (do (when-not (= 2 (count v))
            (throw (ex-info (str (clojure.core/name tag) "." (clojure.core/name k)
                                 ": a payload slot takes [value payload] — got " (pr-str v))
                            {:tag tag :rel k})))
          (list head (first v) (second v)))

      (scalar-slot? slot) (list head v)

      (#{:many :some :set} (:card slot))
      (do (when-not (or (vector? v) (set? v))
            (throw (ex-info (str (clojure.core/name tag) "." (clojure.core/name k)
                                 ": a plural slot takes a vector of targets — got " (pr-str v))
                            {:tag tag :rel k})))
          (cons head (seq v)))

      :else (list head v))))

(defn- map->clauses
  "The {slot → value} authoring map → the internal clause IR (which readers and
   nesting also feed). The map is the author surface; clauses are the mechanism."
  [tag sdef m]
  (mapv #(map-entry->clause tag sdef %) m))

(defn- apply-syntax
  "Run the structure's instance-level `(syntax f)` hook over the authored slots
   map — f : map → map (e.g. Operation rewrites :signature into :in/:out). The
   transform lives in the vocab; core just invokes it."
  [sdef m]
  (if-let [syn (sdef-syntax sdef)] (syn m) m))

(defn- syntax-input
  "The non-nested instance body handed to a `(syntax f)` hook. With no syntax hook,
   the only legal body is one slots map. With a hook, one body form keeps the old
   behavior; multiple forms are passed as a vector so the vocab can own a compact
   domain surface such as `(Operation f signature opts)`."
  [sdef body]
  (cond
    (empty? body) {}
    (and (sdef-syntax sdef) (next body)) (vec body)
    :else (first body)))

(defn- build-instance-form
  "Shared clause-walker behind `value-form` and named `expand-instance`.
   Builds the `->InstanceValue` call with `name-expr` (a string form or nil-literal),
   `doc` (a string or nil) and `value?-expr` (true/false literal). Validates slot
   names; separates scalar clauses from relation clauses; emits target-capture
   forms via `ref-arg->form`.

   §2.1 reader-slot exception: when a slot's target structure declares a `:reader`,
   data literals (symbol/vector/map, not inline `(Tag …)` seqs) in that slot are
   expanded via the reader at macroexpansion time and inlined as value-forms."
  [tag name-expr doc value?-expr clauses & [authored?]]
  (let [sdef    (structure-by-tag tag)
        _       (when-not sdef
                  (throw (ex-info (str "defstructure: unknown structure " tag) {:tag tag})))
        scalar? (fn [c] (let [s (slot-for sdef (keyword (first c)))] (and s (scalar-slot? s))))
        scalars (into {} (for [c clauses :when (scalar? c)
                               :let [slot (slot-for sdef (keyword (first c)))]
                               pair (cond-> [[(keyword "val" (clojure.core/name (first c)))
                                              (if (:form slot)
                                                (list 'quote (unquote-lit (second c)))
                                                (second c))]]
                                      (and (:payload slot) (>= (count c) 3))
                                      ;; A payload carries a companion CODE-FORM (a datalog
                                      ;; query, a predicate `(fn …)`) — stored as DATA, not
                                      ;; evaluated. Strip any authoring quote then re-quote so
                                      ;; the leaf holds the form verbatim (symbols like ?n
                                      ;; survive instead of resolving at runtime).
                                      (conj [(keyword "val" (clojure.core/name (:payload slot)))
                                             (list 'quote (unquote-lit (nth c 2)))]))]
                           pair))
        rels    (mapv (fn [c]
                        (let [rk         (keyword (first c))
                              slot       (slot-for sdef rk)
                              ;; a union slot's targets are plain refs — no single reader applies
                              target-sdef (when (and slot (nil? (:alts slot)))
                                            (structure-by-tag (:target slot)))]
                          (when-not slot
                            (throw (ex-info (str (clojure.core/name tag) ": `"
                                                 (clojure.core/name rk) "` is not a slot")
                                            {:tag tag :rel rk})))
                          (let [[labels target-forms] (parse-clause-arg-forms (rest c) target-sdef authored?)]
                            (rel-map-form rk (:card slot) target-forms labels))))
                      (remove scalar? clauses))]
    `(->InstanceValue ~tag ~name-expr ~doc ~scalars ~rels ~value?-expr)))

(defn ^:export value-form
  "Macroexpansion-time: build the (->InstanceValue ...) form for a ^:value instance —
   anonymous (name=nil) and content-identified (value?=true). The author surface is
   `(Tag {slot → value})`; a clause-vector body is the internal IR readers emit
   (`reader-arg->form` calls this with the reader's expansion)."
  [tag body]
  (let [sdef (structure-by-tag tag)]
    (when-not sdef
      (throw (ex-info (str "defstructure: unknown structure " tag) {:tag tag})))
    (cond
      (and (= 1 (count body)) (map? (first body)))
      (build-instance-form tag nil nil true
                           (map->clauses tag sdef (apply-syntax sdef (first body)))
                           true)

      (and (= 1 (count body)) (:reader sdef) (reader-literal? (first body)))
      (build-instance-form tag nil nil true ((:reader sdef) (first body)))

      :else
      (build-instance-form tag nil nil true body))))

;; ── the named-instance surface: def-emitting, defstructure's mirror ──────────
;; `(Tag sym "doc"? {slot → value}? nested…)` is a TOP-LEVEL def-emitting form — the
;; instance surface mirrors defstructure position-for-position (name symbol, docstring,
;; one map; nested member instances trail where defstructure's laws do). The symbol is
;; the var AND the entity name; nested `(Tag sym …)` instances become sibling `def`s
;; (so cross-refs stay VAR-refs) and route by target-type into the container's slots.

(defn- resolve-struct-tag
  "Resolve a slot/nesting target SYMBOL to its ns-qualified structure tag — the structure's
   identity is its defining namespace + name (a qualified keyword), mirroring its constructor var,
   so co-loaded structures that share a short name no longer collide in one global registry.
   `Any` is the bare wildcard. A symbol that does not resolve yet — a self-reference (`Step` →
   `Step`) or a same-ns forward ref — is assumed to live in the current ns."
  [sym]
  (cond
    (= 'Any sym) :Any
    :else (if-let [v (resolve sym)]
            (keyword (str (ns-name (:ns (meta v)))) (name (:name (meta v))))
            (keyword (str (ns-name *ns*)) (name sym)))))

(defn- nested-instance?
  "A body form `(Tag sym …)` where Tag is a registered structure and sym a symbol — a nested
   named instance to lift (vs a slot/law clause, or an inline ^:value form)."
  [f]
  (and (seq? f) (symbol? (first f)) (>= (count f) 2) (symbol? (second f))
       (structure-by-tag (resolve-struct-tag (first f)))))

(defn- route-slot
  "Which slot a nested instance `kid` routes to in `sdef`: the slot whose target IS its tag — or
   whose union of alternatives (`:alts`) admits it — unless the instance is `:private?`, then the
   `Any`-targeting fallback (the internal :child slot).

   TWO SLOTS ADMITTING ONE TAG IS REFUSED, because nesting routes by TARGET TYPE and nothing else:
   where a structure relates itself twice (`Region` holds a Region as `:child`, as `:interior` and
   as `:may-depend`) the type says which slots are legal and cannot say which was meant. Taking the
   first is the dangerous answer rather than the arbitrary one — nesting a Region inside a Region
   reads as the containment the author drew, lands in `:child`, and a seal the author believed they
   had declared reports nothing while every law over the model stays green. The cure is one line
   longer and unambiguous: author the member as its own top-level instance and name it in the slot
   you mean."
  [sdef {:keys [tag sym private?]}]
  (or (when-not private?
        (let [admit (filter #(or (= (:target %) tag) (some #{tag} (:alts %))) (:slots sdef))]
          (when (next admit)
            (throw (ex-info
                    (str (name (:tag sdef)) ": the nested instance `" sym "` could route to "
                         (str/join ", " (map #(str (:rel %)) admit))
                         " — each admits a " (name tag) ", and nesting routes by target type "
                         "alone, so which one was meant is not written down anywhere. Author `"
                         sym "` as its own top-level instance and name it in the slot you mean.")
                    {:tag (:tag sdef) :nested sym :nested-tag tag
                     :slots (mapv :rel admit)})))
          (:rel (first admit))))
      (some #(when (= (:target %) :Any) (:rel %)) (:slots sdef))))

(def ^:private instance-line-key
  "Var metadata recording the source line an instance was authored on — the only evidence
   `claim-instance-name!` has that two `def`s of one symbol are two INSTANCES rather than one
   instance loaded twice."
  ::instance-line)

(defn- claim-instance-name!
  "Throw when `sym` already names an instance interned in this namespace at a DIFFERENT line.

   An instance's leading symbol is its VAR, so two instances sharing a name in one namespace are
   two `def`s of one var. Clojure allows that silently, and here it is never what was meant: the
   second value replaces the first, and the first's container captured the VAR rather than the
   value, so the container ends up owning the second instance's node. The model then has one
   operation where two were authored, and the missing one surfaces — if at all — as a
   correspondence disagreement several laws away from its cause.

   The LINE is what makes this safe at expansion time. Re-loading a file re-defines every
   instance at the line it already had, so only a genuine second instance — a different line —
   trips it. `ns-interns` rather than `ns-resolve`, because a spec commonly `:refer`s another
   spec's instance var (a `Kind` it takes in a signature) and that var is not this file's to
   collide with."
  [tag sym line]
  (when line
    (when-let [v (get (ns-interns *ns*) sym)]
      (when-let [prev (get (meta v) instance-line-key)]
        (when (not= prev line)
          (throw (ex-info
                  (str (name tag) " " sym ": an instance named `" sym "` was already authored at "
                       "line " prev " of this namespace. An instance's symbol IS its var, so the "
                       "second `def` silently replaces the first — and the first's container "
                       "keeps the var, so it ends up owning THIS node. Rename one of them, or "
                       "give the two containers separate spec files.")
                  {:tag tag :sym sym :line line :shadows-line prev :ns (ns-name *ns*)}))))))
  sym)

(defn- claim-distinct-names!
  "Throw when one top-level form authors two instances under the same symbol — the case
   `claim-instance-name!` cannot see, because neither `def` has run yet when the form expands."
  [tag sym syms]
  (doseq [[dup n] (frequencies syms) :when (> n 1)]
    (throw (ex-info
            (str (name tag) " " sym ": authors " n " instances named `" dup
                 "` — one `def`, so only the last survives and the others are lost. Rename them.")
            {:tag tag :sym sym :duplicate dup :count n})))
  syms)

(defn- enclosing-slots
  "The slots of `sdef` an ENCLOSING instance answers, by mode: `{:enclosing :fill}` (the enclosing
   instance fills it) and `{:enclosing :default}` (it is `[enclosing]` unless written)."
  [sdef mode]
  (filter #(= mode (:enclosing %)) (:slots sdef)))

(defn- enclosed?
  "Whether an instance of `sdef` nested in another's form is OWNED by that one rather than held by
   it: its sort has a slot the enclosing instance fills. Such an instance is never routed into a
   slot of its container — it names the container, the container does not name it — so nesting it
   adds no relation from the container, and the container's content (and digest) is unchanged."
  [sdef]
  (boolean (seq (enclosing-slots sdef :fill))))

(defn- with-enclosing
  "The authored slots map `m` of an instance of `tag` nested in the form of the instance `parent`:
   each slot the enclosing instance fills set to `parent` — refused where the form writes it too,
   since two owners would be one too many — and each slot it defaults set to `[parent]` where the
   form writes none."
  [tag sdef sym parent m]
  (as-> m m
    (reduce (fn [m {:keys [rel]}]
              (when (contains? m rel)
                (throw (ex-info (str (clojure.core/name tag) " " sym ": nested in `" parent "`, whose "
                                     "form it is declared in, so `" parent "` is its " (clojure.core/name rel)
                                     " — it may not also write " rel ". Drop " rel ", or declare it "
                                     "outside the form.")
                                {:tag tag :sym sym :enclosing parent :slot rel})))
              (assoc m rel parent))
            m (enclosing-slots sdef :fill))
    (reduce (fn [m {:keys [rel]}] (if (contains? m rel) m (assoc m rel [parent])))
            m (enclosing-slots sdef :default))))

(declare expand-instance)

(defn ^:export expand-instance
  "Def-emitting + nesting expansion of `(sym \"doc\"? {slot → value}? nested…)` for
   structure `tag` — the named-instance authoring surface. Returns
   {:defs [forms] :sym :tag :syms}: nested named instances are lifted to sibling `def`s
   (cross-refs stay var-refs) and routed by target-type into the container's slots; this
   instance's `def` is last, and `:syms` is every symbol the expansion interns. The leading
   symbol is the name AND the var; `^{:name \"…\"}` metadata on it overrides the entity
   name (the rare case: a name the var can't carry, or same-named instances across cases).

   `form-meta` is the reader metadata of the form being expanded — its `:line` is what lets a
   name collision be told from a re-load. Absent (a programmatic expansion), the collision
   check is skipped rather than guessed at.

   A nested instance whose sort has a slot marked `{:enclosing :fill}` is ENCLOSED rather than
   held: `enclosing`, the symbol of the instance whose form it is written in, fills that slot (and
   any `{:enclosing :default}` slot the form leaves unwritten, as `[enclosing]`), and it is routed
   into no slot of the container. It elaborates to exactly the facts the same form written at top
   level with those slots stated would — notation, not meaning; only its id, which names the
   namespace it is written in, says where."
  ([tag args] (expand-instance tag args nil nil))
  ([tag args form-meta] (expand-instance tag args form-meta nil))
  ([tag args form-meta enclosing]
  (let [sym   (first args)
        more  (rest args)
        doc   (when (string? (first more)) (first more))
        body  (if doc (rest more) more)
        sdef  (structure-by-tag tag)
        _     (when-not sdef
                (throw (ex-info (str "defstructure: unknown structure " tag) {:tag tag})))
        nests (filter nested-instance? body)
        cls   (remove nested-instance? body)
        one   (first cls)
        _     (when-not (or (empty? cls)
                            (and (empty? (rest cls)) (or (map? one) (sdef-syntax sdef)))
                            (and (sdef-syntax sdef) (seq cls)))
                (throw (ex-info (str (clojure.core/name tag) " " sym ": an instance is `("
                                     (clojure.core/name tag)
                                     " name \"doc\"? {slot → value}? nested…)` — got "
                                     (pr-str (vec cls)))
                                {:tag tag :sym sym :body (vec cls)})))
        m     (cond->> (apply-syntax sdef (syntax-input sdef cls))
                (and enclosing (enclosed? sdef)) (with-enclosing tag sdef sym enclosing))
        line  (:line form-meta)
        _     (claim-instance-name! tag sym line)
        kids  (mapv (fn [nf] (let [ktag (resolve-struct-tag (first nf))]
                               (assoc (expand-instance ktag (rest nf) (meta nf) sym)
                                      :private? (boolean (:private (meta (second nf))))
                                      :enclosed? (enclosed? (structure-by-tag ktag)))))
                    nests)
        syms  (claim-distinct-names! tag sym (conj (vec (mapcat :syms kids)) sym))
        routed (->> (remove :enclosed? kids)
                    (group-by #(route-slot sdef %))
                    (map (fn [[rel ks]] (cons (symbol (name rel)) (map :sym ks)))))
        clauses (concat (map->clauses tag sdef m) routed)
        value   (build-instance-form tag (or (:name (meta sym)) (name sym)) doc false clauses true)]
    ;; forward-declare the nested syms so they may cross-reference each other (and the parent
    ;; reference them) in any authoring order — `(var X)` captures the var; its value is read
    ;; later, at assemble time, once every def has run.
    {:defs (concat (when (seq kids)
                     ;; an enclosed kid names this instance before its `def` runs
                     [(cons 'declare (cond-> (mapv :sym kids) (some :enclosed? kids) (conj sym)))])
                   (mapcat :defs kids)
                   [(list 'def (cond-> sym line (vary-meta assoc instance-line-key line)) value)])
     :sym sym :tag tag :syms syms})))

(defn ^{:malli/schema [:=> [:cat :keyword :any] :any]}
  value-literal->iv
  "Build a ^:value InstanceValue for value-structure `tag` from a data `literal`,
   recursing into relation targets via THEIR readers. The ONE value-construction
   path — used by reflection (a slot's type form → its Schema subgraph), so content
   keys match by construction."
  [tag literal]
  (let [sdef    (structure-by-tag tag)
        clauses ((:reader sdef) literal)
        slot-of (fn [k] (some #(when (= k (:rel %)) %) (:slots sdef)))]
    (reduce
     (fn [iv [head & args]]
       (let [sl (slot-of (keyword head))]
         (cond
           (nil? sl)
           (throw (ex-info (str "reader for " tag " emitted unknown clause " head) {:literal literal}))
           (scalar-slot? sl)
           (assoc-in iv [:scalars (keyword "val" (name head))] (first args))
           :else
           ;; relation slot: each arg is a plain target form OR a `[label target]` pair — a vector
           ;; with a SYMBOL head (e.g. an arrow Schema's `[param-name type]` :in entry). Mirror the
           ;; macro's labelled-target handling (parse-clause-arg-forms) so reflection matches
           ;; authoring; malli forms are keyword-headed and bare refs are keywords, so a symbol-headed
           ;; vector unambiguously denotes a label.
           (let [ttag   (:target sl)
                 parsed (mapv (fn [a]
                                (if (and (vector? a) (symbol? (first a)))
                                  {:label (str (first a)) :target (second a)}
                                  {:label nil :target a}))
                              args)]
             (when-not (:reader (structure-by-tag ttag))
               (throw (ex-info (str "cannot reify type form " (pr-str literal) " — slot target "
                                    ttag " has no reader")
                               {:tag tag :literal literal})))
             (update iv :clauses conj
                     (cond-> {:rk (:rel sl) :card (:card sl)
                              :targets (mapv #(value-literal->iv ttag (:target %)) parsed)}
                       (some :label parsed) (assoc :labels (mapv :label parsed))))))))
     (->InstanceValue tag nil nil {} [] true)
     clauses)))

;; ── defstructure (the one form) ──────────────────────────────────────────────

(def ^:private quantifiers
  "Surface quantifier → slot cardinality. `:many` (`:*`) and `:some` (`:+`) are
   SEQUENCES — authoring order is recorded as `:rel/order` and enters value
   identity; `:set` is unordered — order is excluded from identity and duplicate
   targets collapse. The unmarked case is `:one`."
  {:? :optional, :* :many, :+ :some, :set :set})

(defn- parse-slot-entry
  "One slots-map entry `rel → type-expr` of sort `tag` → the attribute it declares
   (`fukan.canvas.core.declared/slot`):

     :reads Model                      one (the default — a bare target)
     :doc   [:? :string]               optional
     :child [:* Node]                  zero or more, ordered
     :child [:* Op Kind Node]          zero or more, a UNION of sorts
     :item  [:+ Item]                  one or more, ordered
     :field [:set Field]               zero or more, unordered identity
     :mode  [:enum \"a\" \"b\"]            a refined scalar, cardinality one

   A quantifier takes malli's props position for slot options: `[:? {:payload :q} :string]`;
   for the default card, lead with the props map: `[{:payload :q} :string]`. `{:enclosing :fill}`
   marks the slot an ENCLOSING instance fills when an instance of this sort is written inside
   another's form, and `{:enclosing :default}` one it defaults to `[enclosing]` (`expand-instance`).
   `{:digest false}` leaves the slot's relations out of the node's digest: for one that repeats
   what the node's content says already (`fukan.canvas.core.assemble/node-digest`).
   The target form: a SYMBOL resolves to a structure tag (a ref-slot; `Any` is the
   wildcard). A KEYWORD or VECTOR is a TYPE FORM (a value-slot): stored verbatim and
   never interpreted by the kernel — the generated law checks values through the
   registered type dialect (`fukan.canvas.core.typing/value-valid?`).

   A UNION target lists ALTERNATIVE structure refs after the quantifier (or props map):
   `[:* A B C]` / `[{} A B]`. Structure refs only (no scalars, no `Any` — a union of
   anything is `Any`), and the generated target-type law checks the disjunction."
  [tag rel v]
  (let [[card props forms] (cond
                             (and (vector? v) (contains? quantifiers (first v)))
                             (let [props (when (map? (second v)) (second v))]
                               [(quantifiers (first v)) props (vec (drop (if props 2 1) v))])
                             (and (vector? v) (map? (first v)))
                             [:one (first v) (vec (rest v))]
                             :else [:one nil [v]])
        form   (first forms)
        union? (> (count forms) 1)
        _ (when union?
            (when-not (every? symbol? forms)
              (throw (ex-info (str "slot " rel ": a union target lists structure refs only — got "
                                   (pr-str v))
                              {:rel rel :form v})))
            (when (some #(= 'Any %) forms)
              (throw (ex-info (str "slot " rel ": Any in a union is just Any — " (pr-str v))
                              {:rel rel :form v}))))
        type-form? (and (not union?)
                        (or (keyword? form) (vector? form)))  ; symbol → structure-ref; else → a type form
        _ (when (and type-form? (#{:some :many :set} card))
            (throw (ex-info
                    (str "defstructure " (name tag) ": scalar slot " rel
                         " must be bare (one) or [:? ...] (optional), not [:" (name card) " ...]")
                    {:structure (name tag) :slot rel :card card})))
        target (cond
                 (symbol? form)  {:sorts (mapv resolve-struct-tag forms)}
                 (and (not union?) (vector? form))  form
                 (and (not union?) (keyword? form)) (keyword (name form))
                 :else (throw (ex-info (str "slot " rel ": unreadable type expression " (pr-str v))
                                       {:rel rel :form v})))]
    (declared/slot tag rel card target props)))

;; ── law combinators: the recurring law shapes, datalog-correct by construction ─
;; A combinator names a law SHAPE at domain altitude and expands to the datalog —
;; the negation is a direct `not-join`, which Cozo's stratified negation evaluates
;; correctly (the datascript wholly-empty-relation gotcha that once forced hand-rolled
;; negation rules is gone). The authored form is kept on the law as :src (the
;; print-dual renders it back).

(defn- qualifier-clauses
  "A combinator's `:when` subject-filter → positive where-clauses on `var`. A scalar MAP
   `{k v}` is sugar for `:val/k`-equality (`[var :val/k v]` per entry); a raw datalog
   clause-VECTOR is spliced verbatim (it uses `var` as the subject, e.g.
   `'[(design ?x) [?xr :rel/kind :child] [?xr :rel/to ?x]]`). nil → none."
  [var when]
  (cond
    (nil? when) []
    (map? when)  (mapv (fn [[k v]] [var (keyword "val" (clojure.core/name k)) v]) when)
    :else        (vec (unquote-lit when))))

(defn- exemption-clauses
  "A combinator's `:unless` exemption → NEGATED where-clauses on `var`. A scalar MAP `{k v}`
   is sugar for `(not [var :val/k v])` per entry; a raw datalog clause-VECTOR has each clause
   negated (`(not c)`). nil → none."
  [var unless]
  (cond
    (nil? unless) []
    (map? unless)  (mapv (fn [[k v]] (list 'not [var (keyword "val" (clojure.core/name k)) v])) unless)
    :else          (mapv (fn [c] (list 'not c)) (unquote-lit unless))))

(defn- combinator-law
  "Expand `(law \"desc\" (combinator …))` into the invariant it states, but for its name:

     (has R :when Q? :unless E?)  every instance (satisfying :when, not :unless) has ≥1 outgoing R
     (has-any R1 R2 …)           … has at least one of the Rs
     (matched-by R :from S? :when Q? :unless E? :scope T?)
                                 every instance is the TARGET of some R (from an S)
     (target R {k v})            every R-target satisfies the value conditions, each read of the
                                 structure the slot R of `slots` is typed to
     (at-most-one R)             at most one incoming R (a unique owner/matcher)

   :when (Q) filters the law's subjects, :unless (E) exempts them — each a scalar map
   `{k v}` (sugar for `:val/k`-equality / its negation) OR a raw datalog clause-vector
   (spliced positive / negated, using `?x` as the subject); :from constrains the matching
   counterpart's structure; :scope (a structure symbol) hosts the law about ANOTHER
   structure's instances (default: self-scoped to the owner)."
  [desc form slots]
  (let [[op & args] form
        kvs    (fn [xs] (apply hash-map xs))
        merged (fn [scope m] (cond-> (merge {:doc desc :src form} m)
                               scope (assoc :scope (resolve-struct-tag scope))))]
    (case op
      has
      (let [[rel & opts] args
            {whenm :when unlessm :unless scope :scope} (kvs opts)]
        (merged scope
                {:offenders '[?x]
                 :violation (conj (into (qualifier-clauses '?x whenm) (exemption-clauses '?x unlessm))
                                  (list 'not-join '[?x] ['?r :rel/from '?x] ['?r :rel/kind rel]))}))
      has-any
      (merged nil
              {:offenders '[?x]
               ;; ?x has NONE of the rels = no outgoing edge for each, conjoined
               :violation (mapv (fn [rel] (list 'not-join '[?x] ['?r :rel/from '?x] ['?r :rel/kind rel]))
                                args)})
      matched-by
      (let [[rel & opts] args
            {whenm :when unlessm :unless scope :scope from :from} (kvs opts)]
        (merged scope
                {:offenders '[?x]
                 :violation (conj (into (qualifier-clauses '?x whenm) (exemption-clauses '?x unlessm))
                                  (apply list 'not-join '[?x]
                                         (concat (when from [['?c :structure/of (resolve-struct-tag from)]])
                                                 [['?r :rel/from '?c] ['?r :rel/kind rel] ['?r :rel/to '?x]])))}))
      target
      (let [[rel whenm] args
            to          (:target (some #(when (= rel (:rel %)) %) slots))]
        (merged nil
                {:offenders '[?x]
                 :violation [['?r :rel/from '?x] ['?r :rel/kind rel] ['?r :rel/to '?t]
                             (apply list 'not-join '[?t]
                                    (cond->> (qualifier-clauses '?t whenm)
                                      (and (map? whenm) (structure-by-tag to)) (cons (list 'is '?t to))))]}))
      at-most-one
      (let [[rel] args]
        (merged nil
                {:offenders '[?x]
                 :violation [['?r1 :rel/kind rel] ['?r1 :rel/to '?x] ['?r1 :rel/from '?a]
                             ['?r2 :rel/kind rel] ['?r2 :rel/to '?x] ['?r2 :rel/from '?b]
                             '[(not= ?a ?b)]]}))
      (throw (ex-info (str "unknown law combinator " op " — expected has, has-any, "
                           "matched-by, target, or at-most-one")
                      {:form form})))))

(defn ^:export sdef->declarations
  "Adapt an sdef (built by the unchanged parser) into typed declaration maps for the registry — a
   pure re-expression of the sdef's fields; the parser is untouched. `:kind :kind` is the node-kind
   membership Term, emitted only for CONCRETE structures (not `eq`/coproduct/derived concepts);
   `:kind :sub` is the genus a species declared, which grows THAT sort's membership rule.
   (Cross-tag correspondence is a separate declaration form — `correspond`, below — lowered on its
   own path through `terms-of`, not merged in here.)"
  [{:keys [slots laws eq relation-element relation-incl derived-rule sub] :as sdef}]
  (concat
   (when-not (or eq relation-element derived-rule) [{:kind :kind}])
   (when sub [{:kind :sub :genus sub}])
   ;; only a sort whose instances carry its tag has slots to check: a derived sort's members are
   ;; other sorts' instances, so a slot law pinned to its tag would pin nothing.
   (when (stored-membership? sdef) (for [sl slots] {:kind :slot :slot sl}))
   (when eq            [{:kind :eq :body eq}])
   (when relation-incl [{:kind :relation-incl :dir (:incl relation-incl) :expr (:expr relation-incl)}])
   (when derived-rule  [{:kind :defrelation :rule derived-rule}])
   (for [law laws] {:kind :free-law :law law})))

;; ── (is ?v Sort) — declaration-site sort resolution ───────────────────────────
;; The ns-PRECISE dual of a bare kind-rule call: `(is ?m Module)` pins ?m to MY Module — the
;; sort resolved at declaration time through the declaring ns's vars (the same requires-based
;; identity an instance reference uses) — where `(Module ?m)` reads ANY co-loaded Module (the
;; deliberate union). Resolution is PARSE-side (the declaring ns is live; the phase line holds —
;; only the signature is consulted); the LOWERING — a `:structure/of` triple for a direct tag,
;; the kind-rule call for a derived/facet concept — is the query compiler's
;; (`fukan.cozo.query/compile-clause`), so a resolved `(is ?v <tag>)` works uniformly in law
;; bodies, rule bodies, and evaluated contexts (which pass the qualified tag — a bare symbol
;; resolves only in a declaration form). A sort must be declared BEFORE the clause that names
;; it (resolution is lexical): use `::Sort` for a same-ns forward reference, the full tag
;; keyword where a require would cycle.

(def ^:private ^:dynamic *self-tag*
  "The tag of the structure currently being DEFINED, bound while its laws parse — so a law may
   say `(is ?s MyOwnSort)` before its own registration exists (the self-reference case)."
  nil)

(defn- resolve-sort-symbol
  "A sort NAME as written in a declaration form → its qualified tag, or nil when nothing here
   answers to it. Resolution is lexical and rides requires, the same identity an instance
   reference uses: the sort being defined (`*self-tag*`, the self-reference case), then a var,
   then a same-ns registered tag — a derived sort interns no var, so only the last route finds one.
   Shared by `(is ?v Sort)` and `(sub Genus)`, which name a sort the same way."
  [target]
  (or (when (and *self-tag* (= (name target) (name *self-tag*))) *self-tag*)
      (when-let [vr (resolve target)]
        (let [m (meta vr)
              t (keyword (str (ns-name (:ns m))) (name (:name m)))]
          (when (structure-by-tag t) t)))
      (let [t (keyword (str *ns*) (name target))]
        (when (structure-by-tag t) t))))

(defn- resolve-is-clause
  "Resolve the sort NAME in one `(is ?v Sort)` clause → `(is ?v <qualified-tag>)`. A symbol
   resolves self-tag first (the defining scope), then by var (requires-based), then by a
   same-ns registered tag (derived sorts intern no var); a keyword passes through
   (validated at compile). Anything else — or an unresolvable symbol — throws, naming the sort."
  [c]
  (if-not (= :is (condition/form c))
    c
    (let [[_ v target] c]
      (when-not (= 3 (count c))
        (throw (ex-info (str "(is …) wants (is ?var Sort): " (pr-str c)) {:clause c})))
      (cond
        (keyword? target) c
        (symbol? target)
        (let [tag (resolve-sort-symbol target)]
          (when-not tag
            (throw (ex-info (str "(is " v " " target "): no structure named " target " resolves here"
                                 " — require its defining namespace (resolution rides requires, like"
                                 " an instance reference), or use ::" target " / the full tag keyword"
                                 " for a forward or cyclic reference")
                            {:clause c :sort target})))
          (list 'is v tag))
        :else
        (throw (ex-info (str "(is …) sort must be a symbol (resolved here) or a qualified tag"
                             " keyword: " (pr-str c)) {:clause c}))))))

(defn- resolve-sorts
  "`clauses`, those inside another too, with every `(is ?v Sort)` sort symbol resolved to its
   qualified tag (`resolve-is-clause`)."
  [clauses]
  (condition/rewrite resolve-is-clause clauses))

;; ── the essential correspondence: two queries + a realization map ─────────────
;; `(correspond [Design ?d Fact ?f] match-body {rel → E})` — the WHOLE bridge declaration.
;; Head = identity (sorts constitutive, design first). Match body = flat identity logic (may
;; reference the ambient `corresponds` — recursion; acyclicity is the author's obligation, a
;; cycle fails at evaluation). Map = TOTAL over the design sort's non-scalar slots; entries are
;; PURE code-graph paths; `nil` = declared-unrealized. Lowers EXCLUSIVELY to rules (pairing,
;; realized-<rel>, per-^:value reflexivity) — definitional, no denials (THE TEST). The term
;; emission (`entry-rules`/`correspond-terms`/`value-reflexivity-terms`) rides with `closure-rules`
;; below; this section is the registry + the authoring macro.

(defonce ^{:private true :fukan/state "the correspondence registry — part of the vocabulary"} corresponds-registry (atom {}))

(defn ^:export register-correspond!
  "Register a correspond config keyed by its sort pair. The completeness guard runs FIRST — every
   non-scalar design slot needs an entry (or nil) — so an under-specified map fails on its own
   terms regardless of who declares it. Then every non-nil entry expression must make at least one
   hop: a ZERO-ADMITTING E (one that matches the empty path — a bare `[:* r]`/`[:? r]`, or a `:cat`
   all of whose parts admit it) is the identity, which would mint an ungroundable reflexive
   `realized-<rel>` rule (a bare `(= from to)` unification Cozo cannot ground), so it throws here.
   Aux extraction preserves zero-admittance, so the raw entry is the faithful test. Then cross-ns
   re-registration THROWS (mirrors `register-structure!`'s relation guard); same-ns replaces (REPL reload)."
  [{:keys [design fact map ns bridge] :as config}]
  (let [k (cond-> [design fact] bridge (conj bridge))]   ; one sort pair may sit in two bridges
    (when-let [sdef (structure-by-tag design)]
      (doseq [sl (remove scalar-slot? (:slots sdef))]
        (when-not (contains? map (:rel sl))
          (throw (ex-info (str "correspond " k ": design slot " (:rel sl)
                               " has no realization entry — state its code path, or nil for "
                               "declared-unrealized") {:pair k :slot (:rel sl)})))))
    (doseq [[rel expr] map :when expr]
      (when (zero-admitting? expr)
        (throw (ex-info (str "correspond " k ": realization entry " rel " ↦ " (pr-str expr)
                             " admits the empty path — the zero case is the identity — state the atom"
                             " or restructure") {:pair k :slot rel :expr expr}))))
    (when-let [prior (get @corresponds-registry k)]
      (when (not= (:ns prior) ns)
        (throw (ex-info (str "correspondence " k " is already declared by " (:ns prior))
                        {:pair k :declared-by (:ns prior) :redeclared-by ns}))))
    (swap! corresponds-registry assoc k config)
    (swap! generation inc)
    k))

(defn ^{:malli/schema [:=> [:catn [:pair :any]] :any]}
  correspond-by-pair [pair] (get @corresponds-registry pair))
(defn ^{:malli/schema [:=> [:cat] [:vector :any]]}
  all-corresponds [] (vals @corresponds-registry))

(defmacro correspond
  "Declare a correspondence — the ENTIRE bridge between a design sort and a fact sort:

     (correspond [Operation ?op Fn ?fn]
       [(named ?op ?n) (named ?fn ?n)
        (contains ?m ?op) (contains ?ns ?fn) (corresponds ?m ?ns)]
       {:in :in  :out :out
        :performs  [:cat [:* :calls] :performs]
        :delegates [:cat :calls [:* [:cat [:not public] :calls]]]})

   A leading keyword NAMES THE BRIDGE the correspondence is a component of:
   `(correspond :domain [Concept ?c Entity ?e] …)`. A bridge is one map between two planes, and its
   components — one per sort — pair and realize through EACH OTHER and through nothing else: the
   pairing relation is `corresponds-<bridge>`, each entry mints `realized-<bridge>-<rel>`, and a
   `corresponds` written in the match body means this bridge's own. Unnamed, a correspondence is
   a component of the one ambient bridge, exactly as before there was a second.

   Pairing joins into the ambient `corresponds`; each entry mints `realized-<rel>` (an E-path
   between witnesses — a `^:value` node is its own witness); coverage classes are READINGS,
   not laws. Checks are ordinary laws over these rules, authored separately."
  [& args]
  (let [[bridge head match rmap] (if (keyword? (first args)) args (cons nil args))]
  (when-not (= (if bridge 4 3) (count args))
    (throw (ex-info "correspond takes [bridge-name]? head match realization-map" {:args args})))
  (when-not (and (vector? head) (= 4 (count head))
                 (symbol? (nth head 0)) (dvar? (nth head 1))
                 (symbol? (nth head 2)) (dvar? (nth head 3)))
    (throw (ex-info "correspond head must be [DesignSort ?d FactSort ?f]" {:head head})))
  (let [[dsym dvar fsym fvar] head
        dtag  (resolve-struct-tag dsym)
        ftag  (resolve-struct-tag fsym)
        match (resolve-sorts match)          ; the SAME (is …) pass law bodies get
        _     (attribute/resolve-clauses structure-by-tag match {dvar #{dtag} fvar #{ftag}})]
    `(register-correspond! {:design ~dtag :fact ~ftag :dvar '~dvar :fvar '~fvar
                            :bridge ~bridge
                            :match '~match :map '~rmap :ns (str *ns*)}))))

(defn- sdefs-with
  "`structure-by-tag`, answering `sdef` for its own tag — a declaration being made reads its own
   slots before it is registered."
  [sdef]
  (fn [tag] (if (= tag (:tag sdef)) sdef (structure-by-tag tag))))

(defn- check-attributes!
  "Refuse a declaration that reads a slot without saying whose, where it is written: `sdef`'s laws and
   its membership body. What it holds stays as authored — the lowering resolves it again, over the
   vocabulary as it then stands."
  [sdef]
  (let [sdefs (sdefs-with sdef)]
    (doseq [law (:laws sdef)] (attribute/resolve-law sdefs law))
    (when-let [body (:eq sdef)] (attribute/resolve-clauses sdefs body {'?e #{(:tag sdef)}}))))

(defn- parse-law
  "(law \"desc\" {:key k :offenders [?vars] :where [clauses] :rules [rules]? :scope <tag|:global>?})
   — or `(law \"desc\" (combinator …) {:key k})`, expanded by `combinator-law`.

   `:key` is required, a keyword: it is the law's identity (its reflected id is
   `<structure id>#law/<key>`), so a law keeps its id however its structure's laws are added to,
   removed or reordered.

   The body is ONE map, unquoted — the declaration cell every other form uses; datalog
   inside a declaration form is data by position, so it is never quoted (quotes are for
   evaluated contexts: the REPL, `q`). The retired kwargs style throws, naming the law.

   :scope controls auto-scoping of the first offender var to a structure:
   absent → the owning structure (the common case: a law about my own
   instances); a tag → that structure (a law whose subject is a related
   structure); :global → no auto-scope (the law is fully explicit).

   `slots` are the slots of the structure whose law it is, which a combinator may ask. The answer is
   the invariant the shape carries: the key is its name, the description its doc, `:where` its
   violation, and an option the form leaves out is left out."
  [slots form]
  (let [[_ desc & body] form]
    (if (and (seq? (first body)) (symbol? (ffirst body)))
      ;; a combinator law: the combinator form followed by an options map holding :key (the one
      ;; law-level option a combinator can't express — the law's identity).
      (let [law  (combinator-law desc (first body) slots)
            opts (second body)]
        (when (or (> (count body) 2) (and (some? opts) (not (map? opts))))
          (throw (ex-info (str "law " (pr-str desc) ": a combinator law takes the combinator form "
                               "and an options map holding its key: (law \"desc\" (has :r) {:key :k})")
                          {:form form})))
        (doseq [k (keys opts)]
          (when-not (= k :key)
            (throw (ex-info (str "law " (pr-str desc) ": a combinator's options map takes only :key, got " k)
                            {:form form :key k}))))
        (when-not (keyword? (:key opts))
          (throw (ex-info (str "law " (pr-str desc) " needs a keyword :key — a law is identified by "
                               "its key: (law \"desc\" (has :r) {:key :my/law-name})")
                          {:form form :key (:key opts)})))
        (assoc (update law :violation resolve-sorts) :name (:key opts)))
      (let [m (first body)]
        (when (keyword? m)
          (throw (ex-info (str "law " (pr-str desc) ": the kwargs body is retired — one unquoted map: "
                               "(law \"desc\" {:offenders [?x] :where […]})")
                          {:form form})))
        (when-not (and (map? m) (empty? (rest body)))
          (throw (ex-info (str "law " (pr-str desc) ": the body is one map or one combinator form: "
                               (pr-str form))
                          {:form form})))
        (doseq [k (keys m)]
          (when-not (#{:key :offenders :where :rules :scope} k)
            (throw (ex-info (str "law " (pr-str desc) ": unknown law option " k
                                 " — allowed: :offenders :where :rules :scope :key")
                            {:form form :key k}))))
        (when-not (keyword? (:key m))
          (throw (ex-info (str "law " (pr-str desc) " needs a keyword :key — a law is identified by "
                               "its key: (law \"desc\" {:key :my/law-name :offenders [?x] :where […]})")
                          {:form form :key (:key m)})))
        (cond-> {:name      (:key m)
                 :doc       desc
                 :offenders (unquote-lit (:offenders m))
                 :violation (expand-clauses (resolve-sorts (unquote-lit (:where m))))}
          (:rules m) (assoc :rules (mapv (fn [[h & b]] (into [h] (resolve-sorts (vec b))))
                                         (unquote-lit (:rules m))))
          (:scope m) (assoc :scope (:scope m)))))))

;; ── refinement: one sort declares it is a kind of another ────────────────────
;; `(sub Genus)` is a declared POSITION of its own, never read out of a membership body — that
;; body is an arbitrary clause vector which may name no sort or several, so deriving a genus from
;; it would be a guess wearing a rule's clothes. Its two halves are independent: the genus a sort
;; names, and whether that sort's own membership is STORED (a tag on its instances, a constructor
;; interned) or DERIVED (whatever its rule derives, no constructor).

(defn- inherited-slots
  "The slots a sort tagged `tag` inherits by refining `genus`. A chain that closes on itself, or that
   names a sort nothing registered, has no slot set to resolve: refused here, so no seam above can
   ever read an incoherent registry."
  [tag genus]
  (let [{:keys [slots broken]} (with-ancestry @structures {:tag tag :sub genus :slots []})]
    (when broken
      (throw (ex-info (if (structure-by-tag broken)
                        (str "refinement cycle: " tag " has genus " broken ", which reaches back to it")
                        (str tag " names genus " broken ", which is not a registered sort"))
                      {:structure tag :genus broken})))
    slots))

(defn- named-function
  "The qualified name of the function a `(reader f)` or `(syntax f)` form names. A declaration holds
   the name, which is data, so a function written in place is refused."
  [sname kind f]
  (when-not (symbol? f)
    (throw (ex-info (str "defstructure " sname ": (" kind " …) names a function — give " (pr-str f)
                         " a defn of its own and name that")
                    {:structure sname :form f})))
  (let [v (resolve f)]
    (cond (var? v)      (symbol v)
          (namespace f) f
          :else         (symbol (str *ns*) (name f)))))

(defn- declared-genus
  "The tag named by the single `(sub Genus)` form in `body`, or nil. Throws on a second one or
   on a name nothing here answers to."
  [sname body]
  (let [forms (filter #(and (seq? %) (= 'sub (first %))) body)]
    (when (> (count forms) 1)
      (throw (ex-info (str "defstructure " sname ": multiple (sub …) forms — a sort names at "
                           "most one genus") {:structure sname})))
    (when-let [[_ target & more] (first forms)]
      (when (seq more)
        (throw (ex-info (str "defstructure " sname ": (sub Genus) names one sort: "
                             (pr-str (first forms))) {:structure sname})))
      (cond
        (keyword? target) target
        (symbol? target)
        (or (resolve-sort-symbol target)
            (throw (ex-info (str "defstructure " sname ": (sub " target ") — no structure named "
                                 target " resolves here. Require its defining namespace (resolution "
                                 "rides requires, like an instance reference), or name the full tag "
                                 "keyword.")
                            {:structure sname :genus target})))
        :else
        (throw (ex-info (str "defstructure " sname ": (sub …) takes a sort symbol or a qualified "
                             "tag keyword: " (pr-str (first forms)))
                        {:structure sname}))))))

(defmacro defstructure
  "Define a structure: its slots (relations-with-laws) and free laws. Registers the
   Lexicon shape it declares and defines a VALUE-RETURNING instantiation macro named `sname`.
   The generated macro returns an `InstanceValue` record: scalar slots go into `:scalars`,
   relation slots into `:clauses` as `{:rk :card :targets [...]}` where each symbol target
   is captured as `(var sym)` (a deferred var reference, safe for forward/cyclic refs).

   Slots are ONE map of `rel → type-expr`; cardinality is a quantifier (bare = one,
   `:?` optional, `:*` zero+ ordered, `:+` one+ ordered, `:set` unordered) — see
   `parse-slot-entry`:

     (defstructure Function \"...\"
       {:takes [:* Type]
        :gives Type}
       (law \"...\" {:key :my/law :offenders [?f] :where [...] :rules [...]?}))

   Instantiate an ENTITY with the generated macro — the surface mirrors defstructure:
   a name symbol (the var AND the entity name; `^{:name \"…\"}` meta overrides), an
   optional docstring, ONE {slot → value} map, then nested member instances where
   defstructure's laws would sit. A plural slot takes a vector (authoring order is
   the sequence order); a labelled target is a `[label target]` pair; a payload
   slot takes `[value payload]`:
     (Function load-model \"doc\" {:takes [[src String] [out String]] :gives Model})
   Entity instances always require the name symbol. Only `^:value` structures are
   anonymous, content-identified expressions: `(Effect :io)`, `(Schema {:kind …})`.

   `^:statement` on the name marks a STATEMENT sort, whose docstring is what its instances SAY: it
   counts in their digests, where every other docstring is presentation and counts in none
   (`fukan.canvas.core.assemble/node-digest`). A species of a statement sort is one too.

   `(sub Genus)` declares that this sort is a KIND OF another: it inherits the genus's slots,
   answers the genus's membership rule, and may add slots and laws of its own. What it may declare
   follows from its own membership. With the tag stored on its instances (the default) it is an
   ordinary sort that happens to be a species — authorable, slot-declaring, law-generating. With
   `(eq …)` beside it, its members are whatever its rule derives among the ones the genus
   already admits, so it declares laws and no slots (a law pinned to a tag nothing carries would
   pin nothing). Restating a slot the genus declares is refused: that duplication is what
   refinement removes, and a species could otherwise weaken a constraint its genus states.

   WHICH TO REACH FOR. Both spell a union, and both lower through `pin-clause` into the same
   generated target-type law — so the choice is not about the check but about who must be edited
   when a case is added. `(eq …)` names the union in ONE place and says what qualifies: a CLOSED
   sum, extended by editing it. `(sub …)` is declared on the MEMBER, so the genus grows without
   being touched: the OPEN sum, and the only spelling that admits a case with nothing existing
   edited. A union local to one slot needs neither — enumerate the targets there
   (`[:* Operation Kind Module]`). Shared CONSTRAINTS belong in a genus `(law …)`, which scopes
   through the kind rule and so reaches every species; shared SLOTS do not, because a species
   that needs a narrower one has nowhere to put it. See doc/MODELLING.md.

   Body forms must be the slots map or (law ...) / (reader ...) / (syntax ...) /
   (pass slot ...) / (eq ...) / (sub ...); a pass NAMES what evaluates a slot's value over a build
   (`fukan.model.pipeline`); anything else is rejected
   at macro-expansion time (a silently-dropped form is a footgun). Correspondence is
   declared EXTERNALLY via `(correspond Target …)`, never inside the defstructure.

   A law's :rules may be recursive, including rule-calls-rule (Cozo computes the
   fixpoint with semi-naive evaluation); keep them tight — they re-run on every check."
  [sname docstring & body]
  (doseq [form body]
    (when-not (or (map? form)
                  (and (seq? form) (#{'law 'reader 'syntax 'pass 'eq 'sub} (first form))))
      (throw (ex-info (str "defstructure " sname ": unknown body form " (pr-str form)
                           " — expected a slots map, (law ...), (reader ...), (syntax ...), "
                           "(pass slot ...), (eq ...) or (sub ...)")
                      {:structure sname :form form}))))
  (when (> (count (filter map? body)) 1)
    (throw (ex-info (str "defstructure " sname ": multiple slots maps — declare all slots in one map")
                    {:structure sname})))
  (let [value?  (boolean (:value (meta sname)))
        tag     (keyword (str (ns-name *ns*)) (name sname))   ; identity = defining ns + name
        sub     (declared-genus sname body)
        ;; a STATEMENT sort's docstring is what its instances say, so it is their content. Marked
        ;; `^:statement`; a species of one is one by its genus
        statement? (boolean (:statement (meta sname)))
        attributes (mapv (fn [[rel v]] (parse-slot-entry tag rel v)) (first (filter map? body)))
        own     (:slots (declared/read-declaration (declared/shape tag nil attributes)))
        ;; the walk that resolves the inheritance is also the one that refuses a cycle
        inherited (when sub (inherited-slots tag sub))
        _       (doseq [sl own]
                  (when (some #(= (:rel sl) (:rel %)) inherited)
                    (throw (ex-info
                            (str "defstructure " sname ": slot " (:rel sl) " is already declared by "
                                 sub " — restating a genus's slot is exactly the duplication "
                                 "refinement removes, and a species restating one could silently "
                                 "weaken a constraint its genus states, which nobody reading the "
                                 "genus would see")
                            {:structure sname :slot (:rel sl) :genus sub}))))
        _       (doseq [sl own :when (attribute/kernel-attr? (keyword "val" (name (:rel sl))))]
                  (throw (ex-info
                          (str "defstructure " sname ": " (:rel sl) " is what the build itself stamps on "
                               "a node, over whatever a slot of that name held — name the slot otherwise")
                          {:structure sname :slot (:rel sl)})))
        slots   (into (vec inherited) own)
        laws   (binding [*self-tag* tag]
                 (mapv #(parse-law slots %) (filter #(= 'law (first %)) body)))
        named-in (fn [kind] (when-let [form (some #(when (= kind (first %)) %) (remove map? body))]
                              (named-function sname kind (second form))))
        ;; how a literal is read as an instance: a ^:value structure's. One with a single scalar slot
        ;; and no reader reads a bare scalar into it (`with-ancestry`)
        reader (named-in 'reader)
        ;; an instance-level authoring-syntax fn (the reader's analogue, raised from a single
        ;; slot's literal to the whole instance arg-tail): applied to the body before clause
        ;; parsing, so a structure owns its surface sugar (e.g. Operation's `->`) — NOT core.
        syntax (named-in 'syntax)
        ;; the pass that evaluates one slot's value over a build, NAMED: the declaration requires no
        ;; evaluator, and a build holding an instance that fills the slot runs it or is refused
        passes   (vec (for [[_ slot f] (filter #(= 'pass (first %)) (remove map? body))]
                        (do (when-not (some #(= slot (:rel %)) own)
                              (throw (ex-info (str "defstructure " sname ": (pass " slot " …) names no slot it declares")
                                              {:structure sname :slot slot})))
                            {:slot slot :by (named-function sname 'pass f)})))
        eq       (some (fn [f] (when (= 'eq (first f)) (resolve-sorts (unquote-lit (second f)))))
                       (filter #(= 'eq (first %)) body))
        ;; DERIVED membership means the sort has no instances of its own: nothing carries its tag,
        ;; so it can hold no slot value and intern no constructor. Laws it may declare — they scope
        ;; through its membership rule, which is exactly what a derived sort has.
        _      (when eq
                 (when (or (seq own) value? reader)
                   (throw (ex-info (str "defstructure " sname
                                        ": a derived sort (eq) is pure derived membership —"
                                        " its members are instances of other sorts, so it may not also"
                                        " declare slots, a reader, or ^:value")
                                   {:structure sname})))
                 (when (> (count (filter #(and (seq? %) (= 'eq (first %))) body)) 1)
                   (throw (ex-info (str "defstructure " sname ": multiple (eq …) forms")
                                   {:structure sname}))))
        shape  (declared/shape tag {:lexicon/doc        docstring
                                    :lexicon/value      (when value? true)
                                    :lexicon/sub        (some-> sub declared/shape-name)
                                    :lexicon/invariants (not-empty laws)
                                    :fukan/statement    (when statement? true)
                                    :fukan/eq           eq
                                    :fukan/reader       reader
                                    :fukan/syntax       syntax
                                    :fukan/passes       (not-empty passes)}
                              attributes)
        _      (check-attributes! (with-ancestry @structures (declared/read-declaration shape)))]
    `(do
       (register-structure! '~shape)
       ~(cond
          eq       nil                                   ; derived sort: no constructor
          value?   `(defmacro ~sname ~docstring [& body#]
                      (fukan.canvas.core.structure/value-form ~tag body#))
          :else    `(defmacro ~sname ~docstring [& args#]
                      (if (symbol? (first args#))
                        ;; def-emitting + nesting: `(Tag sym "doc"? {…} nested…)` interns the var.
                        ;; `&form`'s reader metadata carries the line, which is how a second
                        ;; instance of the same name is told from the same instance loaded twice.
                        (cons 'do (:defs (fukan.canvas.core.structure/expand-instance
                                          ~tag args# (meta ~'&form))))
                        (throw (ex-info (str ~(name sname) ": entity instances require a name symbol; "
                                             "only ^:value structures are anonymous")
                                        {:tag ~tag :args args#}))))))))

(defn- rule-bodies
  "A derived relation's authored `wheres` as the bodies its declaration holds, their sorts
   resolved here and each slot they read checked to say whose it is."
  [wheres]
  (mapv (fn [where]
          (let [body (resolve-sorts (unquote-lit where))]
            (attribute/resolve-clauses structure-by-tag body)
            body))
        wheres))

(defmacro defrelation
  "Declare a RELATION as an ELEMENT — the relation itself, not a slot that happens to use it.
   Three forms, one construct:

   BARE (name + doc only) — a PRIMITIVE relation: its edges come from the `:rel/kind` of whatever
   structures declare a slot of this name, or from other relations' inclusions INTO it (a genus
   is a bare element its species declare `(:sub …)` toward). Its head is explicitly OPEN. The
   declaration claims the name (global presentation identity — a second namespace re-declaring it
   throws), reflects, and owns the doc. With nothing feeding it, it is empty.

     (defrelation :contains \"membership — the genus\")

   INCLUSION (a `(direction expr)` list) — the relation stated as an INCLUSION against an
   expression over other relations, the SAME triple a correspondence relation map uses:
     `(:sub E)`  this relation ⊑ E — every edge of this relation is an E edge. E must be a
                 relation ATOM; the lowering is GENERATIVE (`(E ?a ?b) ⇐ (rel ?a ?b)`), so a
                 law over the including relation sees this one's edges for free.
     `(:sup E)` / `(:eq E)` — this relation ⊒/≡ E: DEFINED from E (`(rel ?a ?b) ⇐ E-clauses`).
                 E is a regular-relation expression — an atom, `[:alt E …]` (one rule per
                 alternative), or a path (`[:cat …]`, `[:+ r]`, `[:* r]` over atoms). `:sup`
                 contributes E to an OPEN head; `:eq` CLOSES the head and rejects any slot or
                 downstream inclusion that would also feed it. An E beyond the fragment is a
                 DERIVED declaration instead.

     (defrelation :child    \"internal membership\"  (:sub :contains))
     (defrelation :view-map \"cross-view link\"      (:eq [:alt :via :contextualizes]))

   DERIVED (a head + a where) — a named CLOSED datalog view with a CUSTOM body: the general
   definitional extension, for anything the inclusion fragment can't say. The closed-head check
   rejects any other contributor to its name. `head` is the rule's
   argument vector; each following body is a clause-vector — ONE body → one rule, MULTIPLE
   bodies → several rules sharing the head, i.e. a RECURSIVE relation (a base clause + a step
   clause that calls the relation). Bodies may reference other injected rules, call predicates,
   and negate. Prefer non-recursive: a vocab-injected rule is folded into EVERY law and query,
   so a recursive one re-evaluates on every check.

     (defrelation :public-call \"a reaches b through only non-public interior — the public call graph\"
       [?a ?b] [(calls ?a ?b)]                                    ; base: a direct call
               [(calls ?a ?m) (not (public ?m)) (public-call ?m ?b)])  ; step: through a ¬public node

   A derived relation may also FEED an open head, by stating `(:sub H)` before its head: every
   row it derives is then a row of `H` as well. This is how a vocabulary adds a custom-bodied
   rule to a relation another vocabulary left open (an accumulative growth, THE TEST's open
   head): the derived relation stays closed under its own name, and `H` — bare, or `(:sup E)` —
   gains one body reading it. The head must have `H`'s arity.

     (defrelation :decides-acyclic \"…\" (:sub :computed-holds) [?c ?c] […])

   A head arg may be an AGGREGATE application — `[?m (count ?op)]` — making the derived
   relation a MEASURE. Plain head vars group; supported aggregates are count/sum/min/max/mean.

   TRANSITIVE CLOSURES are not declared at all: `R+`/`R*` belong to the expression language, and
   the compiler emits every binary relation's closure rules unconditionally — a query pays for a
   closure only when it references it (per-query rule injection is reachability-scoped). The old
   `{:isa …}`/`{:transitive true}` character map and `defrelation-coproduct` are retired — the
   inclusion form states both."
  [rtag docstring & body]
  (let [tag     (keyword (name rtag))
        f       (first body)
        ;; the DECLARING namespace goes with it: a relation's tag is unqualified (its rule name is
        ;; global), so the tag alone cannot say which vocabulary owns it — and anything scoping by tag
        ;; namespace (the declarations golden) would silently skip every relation element.
        emit    (fn [inclusion rule]
                  `(register-structure! '~(declared/relation tag docstring (str *ns*) inclusion rule)))
        rule    (fn [[head & wheres]]
                  (when (empty? wheres)
                    (throw (ex-info (str "defrelation " tag ": a derived relation has a body — a clause vector "
                                         "after its head") {:tag tag :form body})))
                  {:head (unquote-lit head) :bodies (rule-bodies wheres)})]
    (cond
      (map? f)
      (throw (ex-info (str "defrelation " tag ": the character map is retired — state the relation as "
                           "an inclusion: {:isa :g} → (:sub :g); {:transitive true} → nothing (closures "
                           "are the compiler's — R+ works wherever it is referenced)")
                      {:tag tag :form f}))
      (empty? body)
      (emit nil nil)
      ;; a derived relation feeding an open head: `(:sub H) [head] body…`
      (and (seq? f) (= :sub (first f)) (vector? (second body)))
      (let [[_ h] f]
        (when-not (keyword? h)
          (throw (ex-info (str "defrelation " tag ": a derived relation feeds an open head named by "
                               "a relation ATOM, not " (pr-str h)) {:tag tag :form f})))
        (emit {:incl :sub :expr h} (rule (rest body))))
      (and (seq? f) (keyword? (first f)))
      (let [[incl expr] f
            expr (unquote-lit expr)]
        (when-not (#{:sub :sup :eq} incl)
          (throw (ex-info (str "defrelation " tag ": unknown inclusion direction " incl
                               " (one of :sub / :sup / :eq)") {:tag tag :form f})))
        ;; validate the expression EAGERLY, at expansion — a bad E throws here naming the element
        (if (= :sub incl)
          (when-not (keyword? expr)
            (throw (ex-info (str "defrelation " tag ": a within-theory :sub needs a relation ATOM "
                                 "(the included relation accumulates this one's edges); an inclusion "
                                 "into a compound expression is a constraint — state it at the "
                                 "correspondence seam or as a law") {:tag tag :expr expr})))
          (incl-rule-bodies tag expr))
        (emit {:incl incl :expr expr} nil))
      :else
      (emit nil (rule body)))))

;; ── laws: slot-derived + free, run over a db ─────────────────────────────────

(defn- relation-slot-laws
  "Cardinality + target-type laws for a RELATION slot (target is a structure).
   When `target` is `:Any` (the wildcard), the target-type law is skipped —
   any node is accepted; only cardinality laws are emitted. A UNION slot
   (`:alts`) checks the disjunction: the target must be NONE of the alternatives
   to offend (a conjunction of `not`s).

   The TARGET is asked of the algebra (`pin-clause`), so a slot typed to a genus admits a species,
   whose only stored tag is its own. The OWNER stays a literal triple, and always can: a generated
   law's owner is the sort that declared the slot, which has a concrete tag by construction —
   which is what keeps the law engine's scalar type-check hybrid, and it alone pattern-matches
   that triple back out, working untouched.

   A clause list with nothing bound opens on the KIND: Cozo joins in written order, and the kind is
   the literal, so it is an index seek where `:rel/from` with both ends free reads every relation in
   the model. One law per slot of the whole vocabulary pays that, whether or not the project holds
   the sort: on brian (127k relations) 145 ms each, 13 s of a check. A `not-join` is such a list: it
   compiles to a helper no caller's binding reaches."
  [tag {:keys [rel card target alts]}]
  (let [tn (name tag) rn (name rel)
        ;; built only when it is wanted: the wildcard names no sort, so there is nothing to ask
        ;; the algebra about it.
        target-law (fn []
                     {:desc (str tn "." rn " target must be a "
                                 (if alts (str/join "|" (map name alts)) (name target)))
                      :offenders '[?x ?t]
                      :where (into [['?r :rel/kind rel] ['?r :rel/from '?x] ['?r :rel/to '?t]
                                    ['?x :structure/of tag]]
                                   (for [a (or alts [target])]
                                     (list 'not (pin-clause a '?t))))})
        none-law (fn [verb]
                   {:desc (str tn "." rn " " verb " (found none)")
                    :offenders '[?x]
                    :where [['?x :structure/of tag]
                            (list 'not-join ['?x]
                                  ['?r :rel/kind rel] ['?r :rel/from '?x])]})
        several-law (fn [verb]
                      {:desc (str tn "." rn " " verb " (found several)")
                       :offenders '[?x]
                       :where [['?x :structure/of tag]
                               ['?r1 :rel/from '?x] ['?r1 :rel/kind rel]
                               ['?r2 :rel/from '?x] ['?r2 :rel/kind rel]
                               [(list 'not= '?r1 '?r2)]]})]
    (cond-> (if (= target :Any) [] [(target-law)])
      (= card :one)      (conj (none-law "requires exactly one")
                               (several-law "requires exactly one"))
      (= card :some)     (conj (none-law "requires at least one"))
      (= card :optional) (conj (several-law "allows at most one")))))

(defn- value-slot-laws
  "Type-check (+ none for `one`) laws for a VALUE slot (target is a type form — a scalar
   keyword or a refined vector). Every target is passed verbatim to the dialect's
   `value-valid?`; the kernel never interprets type forms. No 'found several' law: plain
   :val/<key> storage is cardinality-one."
  [sdef-of tag {:keys [rel card target]}]
  (let [tn (name tag) rn (name rel)
        val-attr (attribute/stored-name sdef-of tag (keyword "val" (name rel)))
        type-law {:desc (str tn "." rn " value must satisfy " (pr-str target))
                  :offenders '[?x]
                  :where [['?x :structure/of tag]
                          ['?x val-attr '?v]
                          [(list 'fukan.canvas.core.typing/value-valid? target '?v) '?ok]
                          [(list 'false? '?ok)]]}
        none-law {:desc (str tn "." rn " requires exactly one (found none)")
                  :offenders '[?x]
                  :where [['?x :structure/of tag]
                          (list 'not-join ['?x] ['?x val-attr '?_v])]}]
    (cond-> [type-law]
      (= card :one) (conj none-law))))

;; ── closed declaration lowering ──────────────────────────────────────────────
;; Each kernel construct lowers to Terms and/or Laws here — the SOLE rule/law emitter. Both
;; production seams pass through it: `laws-of` (the law side) and
;; `vocab-rules`→`terms-of` (the term side). `fukan.canvas.core.rules` now holds only the fixed
;; substrate rules `terms-of` composes in; the declarations-golden test freezes this emission.

(defn- rule-sym
  "A tag → its SHORT rule symbol — the deliberate cross-namespace union. `(Module ?m)` reads any
   co-loaded Module; `sort-rule-sym` is the precise dual that pins one."
  [kw] (symbol (name kw)))

(defn- admissible-clause
  "The clause confining `v` to the nodes genus `tag` already admits — one `:structure/of` triple per
   stored tag under it, disjoined. Nil when nothing under the genus stores a tag: there is then no
   slot any member could be missing, so nothing to confine.

   A derived refinement's body is arbitrary datalog, so left alone it could derive instances of
   sorts that do not refine the genus at all — making them members of the genus, seen by
   genus-scoped laws and admitted by genus-typed slots, while carrying none of the genus's slots.
   Conjoining this closes that hole in MEMBERSHIP rather than by a law: an excluded candidate is
   simply not a member, so no invalid member exists to report. It cannot ask the genus's own kind
   rule instead — that rule already contains this very body, so the test would hold of every
   derived member by construction and pass exactly when it should fail. Triples over the substrate
   carry no such circularity: a triple cannot be satisfied by a rule body."
  [tag v]
  (let [tags (sort (stored-tags-under tag))]
    (case (count tags)
      0 nil
      1 [v :structure/of (first tags)]
      (apply list 'or-join [v] (for [t tags] [v :structure/of t])))))

(defn- closure-rules
  "The transitive-closure rules for a relation NAME `rname` — `(R+ a b) ⇐ (R a b) ∪ (R a m)(R+ m b)`."
  [rname]
  (let [r+ (symbol (str (name rname) "+"))]
    [[(list r+ '?a '?b) (list rname '?a '?b)]
     [(list r+ '?a '?b) (list rname '?a '?mid) (list r+ '?mid '?b)]]))

;; ── correspondence term emission (the essential construct's rules) ────────────
;; A registered `(correspond [Design ?d Fact ?f] match {rel → E})` lowers to a PAIRING rule (the
;; ambient open `corresponds` head, guarded by both sorts) + one `realized-<rel>` rule per entry +
;; per-`^:value` reflexivity. All definitional — no denials (checks are ordinary laws over these,
;; authored separately). Read by `terms-of` below, alongside the closure/substrate rules.

(defn- distribute-trailing-closure
  "Cozo cannot ground a standalone or-join helper whose reflexive (zero) branch is a bare `(= from to)`
   unification — neither head var is bound by a relation there (`unbound variable`). A path whose FINAL
   step is a zero-admitting closure lowers to exactly that, so rewrite it to make the zero case reuse
   the preceding hop's binding instead: `[:cat P… [:? X]]` → `[:alt [:cat P…] [:cat P… X]]` and
   `[:cat P… [:* X]]` → `[:alt [:cat P…] [:cat P… [:+ X]]]` — both alternatives now ground `to` through
   a relation. Only the :cat-trailing shape (the delegates roll-up `[:cat :calls [:? aux]]`) needs it;
   any other expression passes through unchanged."
  [expr]
  (if (and (vector? expr) (= :cat (first expr)) (>= (count expr) 3)
           (vector? (peek expr)) (#{:? :*} (first (peek expr))))
    (let [body   (vec (rest expr))
          prefix (subvec body 0 (dec (count body)))
          [q x]  (peek body)
          pfx    (if (= 1 (count prefix)) (first prefix) (into [:cat] prefix))]
      [:alt pfx (into [:cat] (conj prefix (if (= q :?) x [:+ x])))])
    expr))

(defn ^{:malli/schema [:=> [:cat :any] :any]}
  pairing-relation
  "The pairing relation of `bridge`, as a rule symbol: `corresponds-<bridge>`, or the ambient
   `corresponds` for the unnamed one (nil). What a reader of a correspondence asks through, so a
   reading of one bridge never counts another's pairs."
  [bridge]
  (if bridge (symbol (str "corresponds-" (name bridge))) 'corresponds))

(defn- realized-sym
  "The realization relation of `rel` in `bridge`: `realized-<rel>` for the unnamed one."
  [bridge rel]
  (symbol (str "realized-" (when bridge (str (name bridge) "-")) (name rel))))

(defn- entry-rules
  "The rules for one realization entry `rel ↦ expr` of correspondence `c`. The `realized-<rel>`
   rule CONJUGATES the fact-graph path with the pairing relation on both ends — a design edge
   `rel(?d, ?e)` is realized when `?d`'s fact witness reaches `?e`'s fact witness along `expr`.
   Compound closure (`[:* C]`/`[:+ C]` over a compound `C`) is legal HERE — it mints an auxiliary
   recursive rule `<realized-name>-s<i>` for `C+` (one-or-more `C`; base + step, the `public-call`
   shape) and folds the quantifier back around that aux ATOM so no extra `+` closure is needed
   (`:+ ↦ aux`, `:* ↦ [:? aux]`). A resulting TRAILING zero-admitting step is then distributed
   (`distribute-trailing-closure`) so its reflexive case stays groundable. Inline `path` contexts
   still reject compound closure. Each rule's variables are rule-local: the aux rules use `?a/?b/?m`."
  [{:keys [dvar bridge]} rel expr]
  (let [rname (realized-sym bridge rel)
        pair  (pairing-relation bridge)
        aux-n (atom 0)
        auxes (atom [])
        ;; rewrite each compound closure bottom-up into a minted aux ATOM before the path steps see it
        expr' (walk/postwalk
               (fn [e]
                 (if (and (vector? e) (#{:* :+} (first e)) (vector? (second e)))
                   (let [q    (first e)
                         c    (second e)
                         aux  (symbol (str rname "-s" (swap! aux-n inc)))
                         base (into [(list aux '?a '?b)]                       ; base: one C
                                    (expand-clauses [(list 'path '?a c '?b)]))
                         step (into [(list aux '?a '?b) (list aux '?a '?m)]    ; step: aux then one C
                                    (expand-clauses [(list 'path '?m c '?b)]))]
                     (swap! auxes conj base step)
                     ;; aux ≡ C+, so [:+ C] is the bare aux and [:* C] is an optional aux (= C*)
                     (if (= q :+) (keyword aux) [:? (keyword aux)]))
                   e))
               expr)
        wd    '?_cd     ; the design node's fact witness
        we    '?_cw     ; the realized design node's fact witness
        e     '?_ce]    ; the realized design node
    (into [(into [(list rname dvar e) (list pair dvar wd)]
                 (concat (reach-clauses (distribute-trailing-closure expr') wd we)
                         [(list pair e we)]))]
          @auxes)))

(defn- correspond-terms
  "All rules one registered correspondence lowers to: the pairing rule + every entry's rules."
  [{:keys [design fact dvar fvar match bridge] rmap :map :as c}]
  (into [(into [(list (pairing-relation bridge) dvar fvar)
                [dvar :structure/of design] [fvar :structure/of fact]]
               ;; inside a named bridge, `corresponds` is that bridge's own pairing: its
               ;; components nest within each other, never within another bridge's
               (attribute/resolve-clauses
                structure-by-tag
                (if bridge
                  (walk/postwalk #(if (and (seq? %) (= 'corresponds (first %)))
                                    (cons (pairing-relation bridge) (rest %))
                                    %)
                                 match)
                  match)
                {dvar #{design} fvar #{fact}}))]
        (mapcat (fn [[rel expr]] (when expr (entry-rules c rel expr))) rmap)))

(defn- value-reflexivity-terms
  "One `corresponds(?v ?v)` rule per `^:value` structure — a content-identified value is its own
   witness, which is what makes the pairing relation total on shared sorts (no case analysis).
   Once for the ambient bridge and once for each of the named `bridges`: every bridge is the
   identity on the values both its planes share."
  [structures bridges]
  (for [bridge (cons nil (sort bridges))
        sd     structures :when (:value? sd)]
    [(list (pairing-relation bridge) '?v '?v) ['?v :structure/of (:tag sd)]]))

;; The kernel declaration algebra is deliberately closed. Vocabulary grows through structures,
;; relations, rules, laws, and derived authoring forms—not by installing new evaluator semantics.
;; This exhaustive lowering is therefore both the implementation and the fail-closed boundary.
(defn- lower-declaration
  [{:keys [kind slot dir expr body rule law] :as declaration} sdef]
  (let [tag   (:tag sdef)
        ;; every body an author wrote leaves here reading the store's own attributes
        sdefs (sdefs-with sdef)]
    (case kind
      :kind
      ;; the short-name rule always; the ns-precise one only for a GENUS, which is the only stored
      ;; sort whose membership `pin-clause` answers by rule rather than by triple.
      {:terms (cond-> [[(list (rule-sym tag) '?e) ['?e :structure/of tag]]]
                (genus? tag) (conj [(list (sort-rule-sym tag) '?e) ['?e :structure/of tag]]))
       :laws []}

      ;; The species grows the genus's rule; the genus's own declaration never changes. This is the
      ;; unary analogue of a `:sub` relation inclusion, which already emits — from the
      ;; CONTRIBUTOR's own clause — a rule whose head names another declaration's relation. It is
      ;; safe for the same reason: a sort's kind rule is not a relation head, so the closed-head
      ;; check has nothing here to close and no genus can be closed against its own species.
      ;; Both of the genus's spellings gain a body, and each reads the species by asking the
      ;; algebra — a triple for a stored species, its precise rule for a derived one.
      :sub
      (let [g (:genus declaration)]
        {:terms [[(list (rule-sym g) '?e) (pin-clause tag '?e)]
                 [(list (sort-rule-sym g) '?e) (pin-clause tag '?e)]]
         :laws []})

      :slot
      (if (scalar-slot? slot)
        {:terms [] :laws (value-slot-laws sdefs tag slot)}
        {:terms [[(list (rule-sym (:rel slot)) '?a '?b)
                  ['?r :rel/from '?a] ['?r :rel/kind (:rel slot)] ['?r :rel/to '?b]]]
         :laws  (relation-slot-laws tag slot)})

      :relation-incl
      (let [r (rule-sym tag)]
        {:terms (case dir
                  :sub       [[(list (rule-sym expr) '?a '?b) (list r '?a '?b)]]
                  (:sup :eq) (mapv #(into [(list r '?a '?b)] %) (incl-rule-bodies tag expr)))
         :laws []})

      ;; both spellings of one membership: the short-name rule (the cross-namespace union) and the
      ;; ns-precise rule `pin-clause` asks by. A stored sort needs no precise rule unless it is a
      ;; genus — its triple already pins it exactly — so derived membership always emits the pair.
      :eq
      (let [body (filterv some?
                          (cond-> (attribute/resolve-clauses sdefs body {'?e #{tag}})
                            (:sub sdef) (conj (admissible-clause (:sub sdef) '?e))))]
        {:terms [(into [(list (rule-sym tag) '?e)] body)
                 (into [(list (sort-rule-sym tag) '?e)] body)]
         :laws []})

      :defrelation
      (let [head (apply list (rule-sym tag) (:head rule))]
        {:terms (mapv (fn [rule-body] (into [head] (attribute/resolve-clauses sdefs rule-body))) (:bodies rule)) :laws []})

      :free-law
      {:terms [] :laws [(attribute/resolve-law sdefs law)]}

      (throw (ex-info (str "unknown declaration kind " kind)
                      {:declaration declaration :structure tag})))))

(defn- binary-rule-names
  "Every relation name `structures` gives a BINARY rule: non-scalar slot kinds, relation elements
   (bare and inclusion elements are binary by construction), and derived relations with a
   two-plain-var head. `terms-of` emits each one's closure `R+` UNCONDITIONALLY: transitive
   closure belongs to the expression language, so its availability is the COMPILER's business,
   not a declaration's (`{:transitive true}` is retired). Two Horn rules apiece; a query pays
   for a closure only when its reachability closure references it — per-query rule injection is
   already reachability-scoped (`cozo.query/vocab-index`)."
  [structures]
  (->> structures
       (mapcat (fn [sd]
                 (concat (map :rel (remove scalar-slot? (:slots sd)))
                         (if-let [h (:head (:derived-rule sd))]
                           (when (and (= 2 (count h)) (every? dvar? h)) [(:tag sd)])
                           (when (:relation-element sd) [(:tag sd)])))))
       (map rule-sym) (distinct) (sort)))

(defn- relation-head-contributions
  "Every declaration that contributes clauses to a relation head. A contribution marked
   `:definition?` is the owning relation element's own definition; slots and `:sub` inclusions are
   external contributors. Used to make open/closed relation semantics an enforced invariant rather
   than prose."
  [sdef]
  (concat
   (for [slot (remove scalar-slot? (:slots sdef))]
     {:head (:rel slot) :owner (:tag sdef) :via :slot})
   (when-let [{:keys [incl expr]} (:relation-incl sdef)]
     [(if (= :sub incl)
        {:head expr :owner (:tag sdef) :via :sub-inclusion}
        {:head (:tag sdef) :owner (:tag sdef) :via incl :definition? true})])
   (when (:derived-rule sdef)
     [{:head (:tag sdef) :owner (:tag sdef) :via :derived :definition? true}])))

(defn- validate-closed-relation-heads!
  "Reject contributors to a CLOSED relation head other than its own definition. Derived
   `defrelation`s and `(:eq E)` inclusions are closed; bare and `(:sup E)` relation elements are
   open. Returns `structures` for threading."
  [structures]
  (let [closed (into {}
                     (for [sdef structures
                           :when (or (:derived-rule sdef)
                                     (= :eq (:incl (:relation-incl sdef))))]
                       [(:tag sdef) (:tag sdef)]))]
    (doseq [{:keys [head owner definition?] :as contribution}
            (mapcat relation-head-contributions structures)
            :let [closed-owner (closed head)]
            :when (and closed-owner
                       (not (and definition? (= owner closed-owner))))]
      (throw (ex-info (str "closed relation " head " is defined by " closed-owner
                           " and cannot also be fed by " owner " via " (:via contribution))
                      {:relation head :defined-by closed-owner :contribution contribution})))
    structures))

(defn- validate-distinct-rule-names!
  "Reject two sorts whose ns-precise kind rules fold (`rule-name`) to one identifier. Returns
   `structures` for threading.

   The fold maps every non-alphanumeric character to `_`, so `my.ns/Foo-Bar` and `my.ns/Foo.Bar`
   land on one name — and the query compiler indexes rules BY that name, merging same-named rules
   by unioning their bodies. Two sorts would then answer for each other under the very name that
   promises precision: the cross-namespace union the precise name exists to abolish, reappearing
   where nothing declares it. The registry as it stands has no collision, which makes this latent
   rather than live, and latent is the kind that surfaces as a wrong answer instead of an error.

   Unlike refinement acyclicity, this is invisible from either colliding declaration — only
   something holding all of them can see it — which is why it is here and not at parse time."
  [structures]
  (doseq [[nm sdefs] (->> structures
                          (filter #(namespace (:tag %)))
                          (group-by #(rule-name (sort-rule-sym (:tag %)))))
          :when (> (count sdefs) 1)]
    (throw (ex-info (str "sorts " (str/join " and " (sort (map #(str (:tag %)) sdefs)))
                         " fold to one rule name (" nm ") — their ns-precise kind rules would union"
                         " into each other. Rename one of them.")
                    {:rule-name nm :tags (mapv :tag sdefs)})))
  structures)

(defn- unfed-terms
  "A rule for every relation `structures` declare open and nothing here feeds: the edges of its own
   name, which is what a slot of that name would contribute, and so none. A declared relation is then
   empty where the vocabulary that feeds it is not loaded; only an undeclared one is refused."
  [structures]
  (let [fed (into #{} (comp (mapcat relation-head-contributions) (map :head)) structures)]
    (for [{:keys [tag relation-element relation-incl derived-rule]} structures
          :when (and relation-element (not relation-incl) (not derived-rule) (not (fed tag)))]
      [(list (rule-sym tag) '?a '?b) ['?r :rel/from '?a] ['?r :rel/kind tag] ['?r :rel/to '?b]])))

(defn ^:export terms-of
  "All derived Terms over `structures` via closed declaration lowering + every binary relation's
   closure rules (`binary-rule-names`) + the fixed substrate rules (`rules/substrate-rules`) —
   the SOLE term emitter, dispatched by `vocab-rules`. The declarations-golden test freezes its
   self-model output.

   The kernel names NO relation of its own: a containment genus and any relation derived from it
  (`within`) are declared by the VOCABULARY as relation elements (`defrelation`), not emitted
   here. (Until 2026-07-17 this hardcoded the symbol `contains`, its closure, and `in-module` —
   code vocabulary welded into the kernel.)

   Each essential correspondence whose DESIGN sort is in `structures` contributes its pairing/
   `realized-*` rules, and every `^:value` structure its `corresponds(?v ?v)` reflexivity — the
   ambient `corresponds` head those definitional rules union into. Scoping the correspondences by
   in-scope design tag mirrors the per-sdef lowering above (which only sees the sdefs it is
   handed), so a subset call — the declarations golden's `self-model-structures` — stays stable
   regardless of which fixtures polluted the global registry."
  [structures]
  (let [structures (-> (vec structures)
                       validate-closed-relation-heads!
                       validate-distinct-rule-names!)
        in-scope   (into #{} (map :tag) structures)
        bridged    (filter #(contains? in-scope (:design %)) (all-corresponds))]
    (vec (distinct (concat (mapcat (fn [sdef]
                                     (mapcat #(:terms (lower-declaration % sdef)) (sdef->declarations sdef)))
                                   structures)
                           (unfed-terms structures)
                           (mapcat closure-rules (binary-rule-names structures))
                           (mapcat correspond-terms bridged)
                           (value-reflexivity-terms structures (distinct (keep :bridge bridged)))
                           rules/substrate-rules)))))

(defn ^{:malli/schema [:=> [:cat :any] :any]}
  laws-of
  "Every law of structure `sdef` — the slot-derived cardinality/type laws plus its free
   `(law …)`s, the same set `check` runs. Public so an alternative engine (the Cozo law
   compiler) can evaluate the identical laws. Dispatched through the declaration handlers
   (no consumer depends on law order — every one treats the result as a set). (Correspondence
   generates no laws — the essential `correspond` construct is definitional-only; coverage and
   adherence are READINGS over the `corresponds`/`realized-*` rules `terms-of` emits, not laws.)"
  [sdef]
  (vec (mapcat #(:laws (lower-declaration % sdef)) (sdef->declarations sdef))))

(defn ^{:malli/schema [:=> [:cat] [:vector :Rule]]}
  vocab-rules
  "The datalog rules derived from the live vocabulary (one per kind + per relation
   slot, plus the fixed substrate rules). Lets queries — and laws (via `check`) — read
   at domain altitude: `(Operation ?s) (within ?s \"…\") (calls ?s ?c)`. Emitted through the
   closed lowering via `terms-of` — the same path the law side (`laws-of`) uses; the
   declarations-golden test freezes this seam's self-model output."
  []
  (terms-of (all-structures)))

;; ── evaluation lives in the ENGINE, not here ─────────────────────────────────
;; `check` (run every law → violations) + its worklist readers (`violations-of`/`violation-names`)
;; live in `fukan.cozo.law`. The kernel DEFINES laws (`laws-of`/`all-structures`); the engine
;; EVALUATES them and depends on the kernel one way — so there is no `structure ↔ law` cycle and no
;; registry. (This was a hollow kernel `check` shell dispatching to a registered backend; that
;; indirection papered over the cycle and is gone.)
