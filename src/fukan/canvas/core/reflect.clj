(ns fukan.canvas.core.reflect
  "GRAMMAR REFLECTION — the registry projected into the model. The structure
   registry is the one piece of fukan that lives OFF the graph; opting in here
   reifies it: every defstructure in the model's namespace closure becomes a
   `Structure` node, so vocab and domain become altitudes on one graph — the
   grammar is queryable, law-checkable, and renderable like everything else.

   The lean shape (no Slot wrapper nodes):
     - a SLOT is an EDGE from its Structure: `:rel/kind :slot/<card>` carries the
       cardinality, `:rel/label` the slot name, `:rel/order` the declaration
       position. Its target is the reified target `Structure` — or, for scalar
       and refined slots, the type dialect's own `^:value Schema` node (`:string`
       reifies as ⟨Schema :string⟩, `[:enum …]` as its Schema subgraph), content-
       deduped with every other use of that type anywhere in the model.
     - a LAW is a node: desc + the datalog as a `:val/form` payload (queryable as
       a form, not decomposed — like a `Lens`'s `:select` code-form leaf).
     - a VOCABULARY is one grammar namespace: `:child` edges to its Structures.
     - a CORRESPONDENCE is a node per registered `(correspond [Design ?d Fact ?f] match map)`:
       `:from`/`:to` edges to its design and codomain Structures, plus the pairing MATCH and realization
       MAP as pr-str'd `:val/match`/`:val/map` leaves.

   Scope: the namespace closure of the tags in use — every namespace that defines
   a tag instantiated in the db, expanded through slot targets, plus
   this namespace itself (the reflection self-reifies: `Structure` gets a
   Structure node). Reflection is PURE (`with-grammar`: db → db′) and re-runs on
   every build, so the reified grammar can never drift from the registry.

   Kernel-native MACHINERY — this is CORE, not the reusable `fukan.common` vocab: reflection is
   grammar-AGNOSTIC (it reifies whatever registry exists, knowing no specific vocabulary), and the
   native build ALWAYS runs it (via `build/with-grammar`). Its meta-grammar (`Structure`/`Law`/
   `Vocabulary`/`Relation`/`Correspondence`) is the tool's vocabulary for describing
   grammars and the bridge presentations between design and fact fragments — the same category as
   the act grammar in `fukan.canvas.core.lens`, so it sits beside it in core. The runtime
   (`check`/`assemble`/`evaluate-lens`) never consults the reflected nodes — they exist only so the
   grammar is viewable as data (the print-dual primer, the `unused-structures` grammar-drift reading).
   The type dialect is reached only through the neutral SPI (`fukan.canvas.core.typing/reflect-type`,
   which returns nil when no dialect is registered), so reflection depends on NO concrete dialect; the
   composition root wires the dialect. Schema's grammar is seeded into the reflection closure by NAME
   (the `fukan.common.typing.malli` string below) so its `^:value` structures reflect even with zero
   Schema instances — a data reference, not a code dependency."
  (:require [clojure.string :as str]
            [fukan.canvas.core.structure :as s :refer [defstructure]]
            [fukan.canvas.core.typing :as typing]))

(def ^:private this-ns (str (ns-name *ns*)))

;; ── the meta-grammar ─────────────────────────────────────────────────────────

(defstructure Law
  "A registered law, reified. `:key` is the law's identity (its key without the colon, the suffix
   of its id); `:query` recaps the :where; the full datalog ({:offenders :where :rules}) rides as
   the `:form` payload."
  {:key   :string
   :desc  :string
   :scope [:? :string]
   :query [{:payload :form} :string]}
  ;; OWNERSHIP — the reflector's self-check. A Law has no independent existence: it is asserted BY a
  ;; Structure (ownership-on-owner), so every reified Law must be the target of some `:law` edge. An
  ;; orphan Law is a defect of THIS reflection, not a modelling mistake — which is why it lives here on
  ;; the reified type (self-scoped to `:fukan.canvas.core.reflect/Law`), not as a design law on a portrait.
  (law "every reified Law is owned by an asserting Structure"
    (matched-by :law)
    {:key :reflect/law-unowned}))

(defstructure Structure
  "A registered defstructure, reified into the graph it defines. Slots are
   `:slot/<card>` edges (see the ns doc), not declared here; `:tag` is the
   instance-join key (an instance's mirror-stringified `:structure/of` names the
   Structure whose `:val/tag` is its colon-prefixed form); a derived sort
   carries its membership datalog as the `:form` payload of `:eq`, and a SPECIES the genus
   its declaration named as a `:sub` edge — an edge rather than a payload because a genus is a
   reflected node, so the meta-grammar gains the relation and a reader can walk it."
  {:tag      :string
   :value    [:? :boolean]
   :law      [:* Law]
   :eq       [:? {:payload :form} :string]
   :sub      [:? Structure]}
  ;; TOTALITY — the reflector's self-check. A Structure's identity IS its defining namespace, so every
  ;; reified Structure is the target of a `:child` edge from its `Vocabulary`. The synthetic `:Any`
  ;; wildcard is not an authored Structure, so it is exempt (:unless its tag is ":Any"). A missing
  ;; Vocabulary is a defect of THIS reflection — hence here, self-scoped to `:fukan.canvas.core.reflect/Structure`.
  (law "every reified Structure is defined in a Vocabulary"
    (matched-by :child :from Vocabulary :unless {:tag ":Any"})
    {:key :reflect/structure-in-no-vocabulary}))

(defstructure Vocabulary
  "One grammar namespace reified as a PRESENTATION FRAGMENT: the Structures (sorts) it defines, the Relation
   elements it declares (`:relation`, from the element's recorded `:ns` — an unqualified relation
   tag cannot carry its namespace, so ownership rides the declaration), and the vocabularies it
   references (`:imports` — DERIVED, never authored: slot targets crossing namespaces, law bodies
   calling another vocabulary's rules, a correspondence's codomain. Entail, don't store — the
   namespace records declaration provenance, while the loaded closure supplies one effective
   presentation). Slot-declared relations that are not elements yet (`:calls`, `:delegates`) belong
   to no fragment — that asymmetry is the relations-first-class residual, visible here. (Named
   Vocabulary, not Grammar:
   the BNF demo owns the `Grammar` tag.)"
  {:child    [:* Structure]
   :relation [:* Relation]
   :imports  [:* Vocabulary]})

(defstructure Relation
  "A reflected relation KIND (`:child`/`:calls`/`:delegates`/…), reified so the grammar's EDGE
   vocabulary is queryable like its node vocabulary (`Structure`). An ELEMENT carries its
   declaration's right-hand side as `:incl` (`:sub`/`:sup`/`:eq`) + `:expr` (the inclusion
   expression, as edn) for an inclusion element, or `:incl` `:eq` + the defining datalog as the
   `:rule` payload for a DERIVED element —
   a definitional extension is definitionally exact. A BARE element (a genus) and a slot-only
   relation (not an element yet — `:calls`, `:delegates`) carry neither. (`:transitive` is gone:
   closures belong to the compiler, not to the relation.) A reflection TOOL, not authored; the
   runtime never reads it."
  {:incl [:? :string]
   :expr [:? :string]
   :rule [:? {:payload :form} :string]})

(defstructure Correspondence
  "A reflected BRIDGE PRESENTATION — one essential `(correspond [Design ?d Fact ?f] match realization-map)`
   seam, reified as a node so the correspondence is data like the presentation fragments it connects (a
   `Law` reflects with its datalog queryable; the whole bridge declaration deserves no less). `:from`/
   `:to` are the design and codomain `Structure`s; `:match` is the pairing query and `:map` the
   realization map, each pr-str'd (a scalar leaf, NOT a `:val/form` payload — both forms carry bare
   keywords the mirror's keyword-leaf stringification would strip, the same reason `Relation` stores
   an inclusion's `:expr` as edn). Coverage classes are READINGS of the pairing join, not reflected
   here. A reflection TOOL, not authored; the runtime never reads it."
  {:from  Structure
   :to    Structure
   :match [:? :string]
   :map   [:? :string]})

;; ── the reflector ─────────────────────────────────────────────────────────────

(defn- structure-id [tag] (str tag))   ; ":ns/Name" — the colon keeps it clear of var-ids

(defn- target-ns [t] (when (and (keyword? t) (namespace t)) (namespace t)))

(defn- rule-calls
  "The rule NAMES called by a seq of datalog clauses — every list clause `(rule …)`, recursing
   through the negation/disjunction/measure wrappers. Conservative: vector clauses (datom
   patterns and `[(pred …)]` predicate bindings) call no rules — a predicate is a Clojure var,
   a different category."
  [clauses]
  (letfn [(walk [c]
            (when (and (seq? c) (symbol? (first c)))
              (let [[op & args] c]
                (case op
                  (not or and)       (mapcat walk args)
                  (not-join or-join) (mapcat walk (rest args))    ; drop the leading var vector
                  measure            (mapcat walk (drop 2 args))  ; (measure ?out (agg ?v) body…)
                  [(name op)]))))]
    (set (mapcat walk clauses))))

(defn- sdef-clauses
  "Every datalog clause an sdef's own declarations carry: its laws' `:where` (+ the bodies of any
   inline `:rules`) and its `eq` membership body. The clause surface the presentation-fragment
   derivations (closure + imports) walk for cross-vocabulary rule calls."
  [sd]
  (concat (mapcat (fn [l] (concat (:where l) (mapcat rest (:rules l)))) (:laws sd))
          (:eq sd)))

(defn- expr-atoms
  "The relation names an inclusion expression references — the atoms of the regular term
   (`[:alt :via :contextualizes]` → via, contextualizes)."
  [e]
  (cond (keyword? e) [(name e)]
        (vector? e)  (mapcat expr-atoms (rest e))
        :else        nil))

(defn- element-refs
  "The names a relation ELEMENT's own declaration references: its derived bodies' rule calls
   and its inclusion expression's atoms (an inclusion is a cross-fragment reference like any
   other — `:child (:sub :contains)` reaches grouping)."
  [el]
  (concat (rule-calls (apply concat (:bodies (:derived-rule el))))
          (expr-atoms (:expr (:relation-incl el)))))

(defn- ns-closure
  "Expand seed namespaces to a fixpoint through everything a presentation fragment in scope REACHES: its
   structures' slot targets, its correspondences' fact tags, and — resolved through
   `resolve-call` (rule name → declaring ns) — the rules its laws and owned relation elements
   call, and the genus each species names. So a reified slot's target Structure, a
   Correspondence's codomain, a species' genus, and every imported vocabulary (even one
   contributing only relations, like a genus-declaring primitive vocab) are always present."
  [seed resolve-call]
  (loop [nss (set seed)]
    (let [nxt (into nss
                    (concat
                     (for [sd (s/all-structures)
                           :when (contains? nss (some-> (:tag sd) namespace))
                           n    (concat (keep target-ns (mapcat #(or (:alts %) [(:target %)]) (:slots sd)))
                                        (keep target-ns [(:sub sd)])
                                        (keep (fn [c] (when (= (:design c) (:tag sd)) (target-ns (:fact c))))
                                              (s/all-corresponds))
                                        (keep resolve-call (rule-calls (sdef-clauses sd))))
                           :when n]
                       n)
                     (for [sd (s/all-structures)
                           :when (and (nil? (namespace (:tag sd))) (contains? nss (:ns sd)))
                           n    (keep resolve-call (element-refs sd))
                           :when n]
                       n)))]
      (if (= nxt nss) nss (recur nxt)))))

(defn- key-text
  "A law's key as it is written without its colon — `:fabric/support-cyclic` →
   `\"fabric/support-cyclic\"` — the text its id and its `:key` slot carry."
  [k]
  (subs (str k) 1))

(defn- law-id
  "The `:entity/id` of the law keyed `k` on the structure whose id is `sid`:
   `<sid>#law/<key without its colon>`. A law's identity is its key, so the id names no position."
  [sid k]
  (str sid "#law/" (key-text k)))

(defn- reflect-structure
  "One sdef → {:nodes … :rels …} for its Structure node, Law children, slot edges,
   the genus it names, and any Schema value targets."
  [{:keys [tag doc laws value? eq sub] :as sdef}]
  (let [sid  (structure-id tag)
        ;; the AUTHORED slots, not the effective ones: this graph is a presentation of
        ;; DECLARATIONS, and the print-dual reads it back as the declaration somebody wrote. A
        ;; species rendered with its genus's slots spliced in would no longer be the form it
        ;; renders. The checker reads the effective set straight off the sdef and is unaffected.
        slots (s/authored-slots sdef)
        ;; a correspondence is NOT stamped here: the bridge reflects as its own `Correspondence` node
        ;; (see `reflect-correspondence`), decomposed — not a payload blob on the design Structure.
        node (cond-> {:entity/id sid :structure/of ::Structure
                      :entity/name (name tag) :val/tag (str tag)}
               doc         (assoc :entity/doc doc)
               value?      (assoc :val/value true)
               eq          (assoc :val/eq (pr-str eq) :val/form eq))
        slot-bits
        (->> slots
             (map-indexed
              (fn [i sl]
                (let [label  (name (:rel sl))
                      kind   (keyword "slot" (name (:card sl)))
                      props* (not-empty (dissoc sl :rel :card :target :type-form? :payload :alts))
                      mk     (fn [suffix tid emitted any?]
                               {:emitted emitted
                                :any?    any?
                                :rel     (cond-> {:rel/id   (str sid "|" (name kind) "|" label suffix)
                                                  :rel/from [:entity/id sid] :rel/kind kind
                                                  :rel/to   [:entity/id tid]
                                                  :rel/label label :rel/order i}
                                           (:payload sl) (assoc :rel/payload (:payload sl))
                                           props*        (assoc :rel/props (pr-str props*)))})]
                  ;; a UNION slot reflects as one edge per alternative (same label + order; the
                  ;; alt position rides the id suffix — the print-dual regroups by label)
                  (if-let [alts (:alts sl)]
                    (map-indexed (fn [j a] (mk (str "|" j) (structure-id a) nil false)) alts)
                    [(if (s/scalar-slot? sl)
                       ;; no dialect, no target to point the edge at: refuse rather than drop the
                       ;; slot, which would leave a reflected grammar that silently lies
                       (let [sub (or (typing/reflect-type (:target sl))
                                     (throw (ex-info (str "reflecting " tag "'s scalar slot "
                                                          (:rel sl) " (" (pr-str (:target sl))
                                                          ") needs a registered type dialect — "
                                                          "require the type grammar (e.g. "
                                                          "fukan.common.typing.malli) or register "
                                                          "one at the composition root")
                                                     {:structure tag :slot (:rel sl)
                                                      :target (:target sl)})))]
                         (mk "" (:id sub) sub false))
                       (mk "" (structure-id (:target sl)) nil (= :Any (:target sl))))]))))
             (mapcat identity))
        ;; the genus is a declared POSITION, so it reflects as what the declaration NAMED — never
        ;; inferred from a membership body or a slots map, which is what lets the print-dual emit
        ;; it back from the graph alone.
        genus-rel (when sub
                      {:rel/id   (str sid "|sub")
                       :rel/from [:entity/id sid] :rel/kind :sub
                       :rel/to   [:entity/id (structure-id sub)]})
        ;; a law is identified by its KEY, never its position: adding, removing or reordering a
        ;; structure's laws renames none, so whatever traces or cites a law by id keeps it.
        ;; `register-structure!` has refused a law without a key and two sharing one.
        law-bits
        (map
         (fn [law]
           {:node (cond-> {:entity/id (law-id sid (:key law)) :structure/of ::Law
                           :val/key   (key-text (:key law))
                           :val/desc  (:desc law)
                           :val/query (pr-str (:where law))
                           ;; :src = the authored combinator form, when the law was
                           ;; authored through one (the print-dual renders it back). A law
                           ;; written out says its :rules though it has none: the node's
                           ;; digest is of this text, and a judgement holds by the digest
                           :val/form  (if (:src law)
                                        (select-keys law [:offenders :where :rules :src])
                                        {:offenders (:offenders law) :where (:where law) :rules (:rules law)})}
                    (:scope law) (assoc :val/scope (str (:scope law))))
            :rel  {:rel/id   (str sid "|law|" (key-text (:key law)))
                   :rel/from [:entity/id sid] :rel/kind :law
                   :rel/to   [:entity/id (law-id sid (:key law))]}})
         laws)]
    {:any? (boolean (some :any? slot-bits))
     :nodes (into [node] (concat (mapcat (comp :nodes :emitted) slot-bits)
                                 (map :node law-bits)))
     :rels  (vec (concat (mapcat (comp :rels :emitted) slot-bits)
                         (map :rel slot-bits)
                         (when genus-rel [genus-rel])
                         (map :rel law-bits)))}))

(defn- reflect-correspondence
  "One registered essential correspondence config → its `Correspondence` node. `:from`/`:to` edges target
   the reified design and codomain `Structure`s (both guaranteed present when the config is in scope —
   the caller filters on both namespaces). The pairing MATCH and the realization MAP ride as pr-str'd
   `:val/match`/`:val/map` scalar leaves — NOT a `:val/form` payload, because both forms carry bare
   keywords the mirror's keyword-leaf stringification would strip (the same reason `Relation` stores
   an inclusion's `:expr` as edn); the pr-str scalar round-trips faithfully."
  [{:keys [design fact match] rmap :map}]
  (let [mid   (str "correspondence:" design "↦" fact)
        mnode {:entity/id mid :structure/of ::Correspondence
               :entity/name (str (name design) "↦" (name fact))
               :val/match (pr-str match)
               :val/map (pr-str rmap)}]
    {:nodes [mnode]
     :rels  [{:rel/id (str mid "|from") :rel/from [:entity/id mid]
              :rel/kind :from :rel/to [:entity/id (structure-id design)]}
             {:rel/id (str mid "|to") :rel/from [:entity/id mid]
              :rel/kind :to :rel/to [:entity/id (structure-id fact)]}]}))

(defn ^{:malli/schema [:=> [:catn [:tags [:vector :any]] [:extra-seeds [:vector :any]]] :map]}
  reflect
  "PURE, db-agnostic: the model's reified-grammar `{:nodes :rels}` for the structure `tags` in use
   (the `:structure/of` values, as keywords) + `extra-seeds` (ns-name strings added to the reflection
   closure, so a zero-instance grammar stratum still reflects). The caller inserts the datoms onto
   its Cozo substrate (the native build's upsert insert)."
  [tags extra-seeds]
  (let [;; relation ELEMENTS — read from the FULL registry: an element's tag is unqualified
        ;; (`:contains`), so it belongs to no vocabulary namespace and an ns-filter would drop it.
        ;; (That global name is also why a cross-namespace re-declaration is a collision — caught
        ;; loudly at registration.)
        rel-elems  (into {} (for [sd (s/all-structures) :when (:relation-element sd)]
                              [(:tag sd) sd]))
        ;; rule-call → declaring fragment, for the closure and the derived `:imports`: relation
        ;; elements first, then structure short names (kind rules) when globally unambiguous; a
        ;; trailing `+` resolves to its base relation (the closure rides the declaration).
        ;; Unresolvable names (substrate rules, slot-only relations — no fragment owns those
        ;; yet) contribute nothing.
        elem-ns    (into {} (for [[rk el] rel-elems :when (:ns el)] [(name rk) (:ns el)]))
        short-ns   (let [by-short (group-by (comp name :tag)
                                            (filter (comp namespace :tag) (s/all-structures)))]
                     (into {} (for [[n gs] by-short
                                    :let [gnss (distinct (map (comp namespace :tag) gs))]
                                    :when (= 1 (count gnss))]
                                [n (first gnss)])))
        resolve-call (fn [nm]
                       (let [nm (cond-> nm (str/ends-with? nm "+") (subs 0 (dec (count nm))))]
                         (or (elem-ns nm) (short-ns nm))))
        ;; seed with this ns (the reflection self-reifies), the Schema dialect's (reflection emits
        ;; Schema value targets, so their grammar must be present), and any caller-supplied seeds
        nss    (ns-closure (into (conj (set (keep target-ns tags)) this-ns "fukan.common.typing.malli")
                                 (map str (or extra-seeds [])))
                           resolve-call)
        sds    (->> (s/all-structures)
                    (filter #(contains? nss (some-> (:tag %) namespace)))
                    (sort-by (comp str :tag)))
        bits   (map reflect-structure sds)
        grouped (group-by (comp namespace :tag) sds)
        ;; FRAGMENT provenance: an element belongs to the Vocabulary of its declaring `:ns` (the
        ;; declaration records it precisely because the unqualified tag cannot) — reflected when
        ;; that vocabulary is in scope
        rel-owned  (for [[rk el] rel-elems :when (contains? nss (:ns el))] [(:ns el) rk])
        vocab-nss  (into (set (keys grouped)) (map first rel-owned))
        ;; the DERIVED imports of one vocabulary: the fragments it actually reaches — slot
        ;; targets crossing namespaces and every name its laws / owned relation elements
        ;; reference that another fragment declares
        imports-of (fn [vns]
                     (let [called (into (set (mapcat (comp rule-calls sdef-clauses) (grouped vns)))
                                        (mapcat (fn [[_ el]] (when (= vns (:ns el)) (element-refs el)))
                                                rel-elems))
                           slot-t (for [sd (grouped vns), sl (:slots sd)
                                        :when (not (s/scalar-slot? sl))
                                        t (or (:alts sl) [(:target sl)])
                                        :let [n (target-ns t)] :when n] n)]
                       (->> (concat (keep resolve-call called) slot-t)
                            (filter #(and (not= % vns) (contains? vocab-nss %)))
                            set)))
        vocabs (for [vns (sort vocab-nss)
                     :let [vid (str "vocabulary:" vns)]]
                 {:node {:entity/id vid :structure/of ::Vocabulary :entity/name vns}
                  :rels (concat
                         (for [m (grouped vns)]
                           {:rel/id   (str vid "|child|" (:tag m))
                            :rel/from [:entity/id vid] :rel/kind :child
                            :rel/to   [:entity/id (structure-id (:tag m))]})
                         (for [[ens rk] rel-owned :when (= ens vns)]
                           {:rel/id   (str vid "|relation|" (name rk))
                            :rel/from [:entity/id vid] :rel/kind :relation
                            :rel/to   [:entity/id (str "relation:" (name rk))]})
                         (for [b (sort (imports-of vns))]
                           {:rel/id   (str vid "|imports|" b)
                            :rel/from [:entity/id vid] :rel/kind :imports
                            :rel/to   [:entity/id (str "vocabulary:" b)]}))})
        any    (when (some :any? bits)
                 [{:entity/id ":Any" :structure/of ::Structure
                   :entity/name "Any" :val/tag ":Any"
                   :entity/doc "The wildcard target — any node."}])
        ;; reflect relation KINDS — one Relation node per relation ELEMENT (`defrelation`: bare,
        ;; inclusion, or derived) UNIONed with every distinct (non-scalar) slot kind. Completes
        ;; grammar reflection: edge-kinds reified, not just node-types. A genus (`contains`) has no
        ;; slot of its own and is reflected purely from its element; an element's right-hand side
        ;; reflects as `:incl`+`:expr` for an inclusion, `:incl :eq` + the `:rule` payload for a
        ;; derived definition.
        rel-slots  (remove s/scalar-slot? (mapcat :slots sds))
        relation-nodes
        (for [rk    (sort-by name (into (set (keys rel-elems)) (map :rel rel-slots)))
              :let  [el   (get rel-elems rk)
                     incl (:relation-incl el)
                     dr   (:derived-rule el)]]
          (cond-> {:entity/id (str "relation:" (name rk)) :structure/of ::Relation :entity/name (name rk)}
            (:doc el) (assoc :entity/doc (:doc el))
            incl      (assoc :val/incl (pr-str (:incl incl)) :val/expr (pr-str (:expr incl)))
            ;; a derived element is definitionally exact — :eq to its own rule
            dr        (assoc :val/incl ":eq" :val/rule (pr-str dr) :val/form dr)))
        ;; the essential correspondences in scope — read from the NEW registry (`all-corresponds`),
        ;; keyed by sort pair; reflected only when BOTH endpoints' vocabularies are in the closure so
        ;; the `:from`/`:to` edges never dangle.
        correspondences (for [c (s/all-corresponds)
                              :when (and (contains? nss (namespace (:design c)))
                                         (contains? nss (namespace (:fact c))))]
                          (reflect-correspondence c))
        nodes  (concat (mapcat :nodes bits) (map :node vocabs) any relation-nodes
                       (mapcat :nodes correspondences))
        rels   (concat (mapcat :rels bits) (mapcat :rels vocabs) (mapcat :rels correspondences))
        ;; a slot referencing a tag NOBODY registered is a dangling grammar ref — fail with the tag,
        ;; not a cryptic missing-entity error.
        known  (into #{} (map :entity/id) nodes)]
    (doseq [r rels
            :let [[_ tid] (:rel/to r)]
            :when (and (str/starts-with? tid ":") (not (contains? known tid)))]
      (throw (ex-info (str "grammar reflection: " tid " is referenced by a slot but no such "
                           "structure is registered — dangling grammar reference "
                           "(check the defining ns is required)")
                      {:rel r})))
    {:nodes (vec nodes) :rels (vec rels)}))
