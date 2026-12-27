(ns fukan.common.extraction.lexicon.domain
  "A Lexicon DOMAIN read out of source: what may be done with a vocabulary's words.

   `(lexicon.core/domain vocabulary {:behaviour [b …] :actors [a …] :scenarios [s …] :clock a …})`
   takes literal data — each behaviour a quoted map `{:lexicon/behaviour entity :lexicon/queries …
   :lexicon/requirements … :lexicon/actions … :lexicon/consequences … :lexicon/obligations …
   :lexicon/invariants …}` beside the entity whose lifecycle it moves, each actor and scenario a
   quoted map too — so it is read as forms like the vocabulary it is declared over, and nothing of
   the adopter's is loaded. The call is recognised as the vocabulary's is, through the file's `ns`
   form, and every name in it is followed to its `def` (through an alias or a referred name, to a
   vector of names or a quoted map). What is recognised and cannot be read as a literal THROWS.

   The facts, beside the vocabulary's (`fukan.common.extraction.lexicon`, which reads the
   lifecycles and multiplicities on the attributes themselves):

     each `domain` call             → Domain       (its clock)
     each query, requirement        → Query, Requirement   (the attributes they read, the queries
                                                            they call, a group's members)
     each action                    → Action       (who may take it, what it requires, reads and
                                                    writes, the lifecycle edges it moves along,
                                                    its named outcomes, the command it enacts)
     each named outcome of one      → Outcome
     each consequence               → Consequence  (what it listens to, and as an action does)
     each obligation                → Obligation   (its actor, the actions it is discharged by)
     each invariant                 → Invariant    (the entity it is about, what it reads)
     each actor                     → Actor        (the views it sees, the actions it assumes of
                                                    itself)
     each scenario                  → Scenario     (the actions its steps take)
     a word named and not declared  → Unresolved   (and what named it)

   A word is resolved here or it is Unresolved: a name pointing at nothing could not assemble, and
   an unresolved word is a finding, not a load error.

   THE TEST: the producer adds facts; the domain's LAWS (below, riding `Unresolved`) are verdict's
   static laws (`verdict.model/problems`) stated as datalog over them — so `fukan check` reports,
   over source, what verdict refuses over a loaded domain. A law about an edge is gated on a domain
   being declared: a vocabulary with no behaviour declares no way of moving anything."
  (:require [clojure.string :as str]
            [fukan.canvas.core.structure :refer [defstructure]]
            [fukan.canvas.core.substrate :as sub]
            [fukan.common.extraction.clojure.method :refer [Method]]
            [fukan.common.extraction.lexicon :as lx :refer [Attribute Edge Entity State View]]
            [fukan.common.extraction.lexicon.decider :as decider]
            [fukan.common.extraction.source :as source]))

;; ── the FACT vocabulary ──────────────────────────────────────────────────────

(defstructure Domain
  "One declared domain (`lexicon.core/domain`): named for the var holding it. `:domain-clock` is
   the attribute holding the time now, when it names one."
  {:domain-clock [:? Attribute]})

(defstructure Actor
  "Who acts on the domain: the person, a machine, a job. `:sees` the named views it is given,
   `:assumes` the actions it promises something of (a promise the system is never held to)."
  {:sees    [:* View]
   :assumes [:* Action]})

(defstructure Query
  "A named question over the domain, called in a condition as a rule. Named by its symbol."
  {:behaviour-of    [:? Entity]
   :reads-attribute [:* Attribute]
   :calls-query     [:* Query]})

(defstructure Requirement
  "A condition an action requires, with the reason the system refuses it for when it fails — or a
   group, the requirements it stands for (`:groups`), in order. Named by its symbol."
  {:behaviour-of    [:? Entity]
   :reads-attribute [:* Attribute]
   :calls-query     [:* Query]
   :groups          [:* Requirement]
   :refusal         [:? :string]})

(defstructure Outcome
  "One named outcome (`:cases`) of an action: where it may end, with what it requires and moves
   there beside the action's own. Its name is the case's."
  {:requires         [:* Requirement]
   :reads-attribute  [:* Attribute]
   :calls-query      [:* Query]
   :writes-attribute [:* Attribute]
   :moves            [:* Edge]})

(defstructure Action
  "What an actor may do to the domain. `:by-actor` who may take it; `:requires` the requirements
   it names; `:moves` the lifecycle edges its moves and `:move` effects may take (a move to or
   from a variable may take any edge it matches); `:outcome` its named outcomes. `:enacts` is the
   command it is carried out by in the system (the `:command` of its `:enacts`), when it names
   one, and `:realized-by` the `defmethod`s carrying that command out
   (`fukan.common.extraction.lexicon.decider`)."
  {:behaviour-of     [:? Entity]
   :by-actor         [:* Actor]
   :requires         [:* Requirement]
   :reads-attribute  [:* Attribute]
   :calls-query      [:* Query]
   :writes-attribute [:* Attribute]
   :moves            [:* Edge]
   :outcome          [:* Outcome]
   :enacts           [:? :string]
   :realized-by      [:* Method]
   :refusal          [:? :string]})

(defstructure Consequence
  "What follows, in the same step, from what happened: `:listens-to` its trigger — an action
   completed, a state entered, an entity created, a time passing. Then as an action: what it
   reads, writes and moves, and the command it is carried out by, when it names one."
  {:behaviour-of     [:? Entity]
   :listens-to       [:* Action State Entity Attribute]
   :reads-attribute  [:* Attribute]
   :calls-query      [:* Query]
   :writes-attribute [:* Attribute]
   :moves            [:* Edge]
   :enacts           [:? :string]
   :realized-by      [:* Method]})

(defstructure Obligation
  "What an actor owes while a condition holds (`:whenever`, what it reads), discharged by one of
   the actions it `:owes`."
  {:behaviour-of    [:? Entity]
   :owed-by         [:? Actor]
   :owes            [:* Action]
   :reads-attribute [:* Attribute]
   :calls-query     [:* Query]})

(defstructure Invariant
  "What must always hold, as the breach it rules out, `:about` one entity. `:system` is the
   system's own name for the breach, when it gives one."
  {:behaviour-of    [:? Entity]
   :about-entity    [:? Entity]
   :reads-attribute [:* Attribute]
   :calls-query     [:* Query]
   :system          [:? :string]})

(defstructure Scenario
  "What the domain is for, as steps taken: `:exercises` the actions its steps take."
  {:exercises [:set Action]})

(defstructure Unresolved
  "A word a declaration names that the domain does not declare: an action, an actor, a query, a
   requirement, a view, an attribute, a lifecycle state. `:word` is what kind of word and the word
   (`requirement job/asked`); `:mentioned-by` the declarations naming it."
  {:word         :string
   :mentioned-by [:* Query Requirement Action Outcome Consequence Obligation Invariant Actor
                  Scenario Domain]}

  ;; ── the domain LAWS ─────────────────────────────────────────────────────────────────────────
  ;; verdict's static laws (`verdict.model/problems`), over the facts. They ride this structure for
  ;; the reason the correspondence laws ride their codomains: the offender sorts are spread over
  ;; this namespace and the vocabulary's, and a law names its sorts with `is`. Each is global; the
  ;; edge law is gated on a declared Domain.

  (law "every word a domain declaration names is declared"
    {:scope     :global
     :key       :domain/word-unresolved
     :offenders [?u ?d]
     :where     [(is ?u ::Unresolved) (mentioned-by ?u ?d)]})

  (law "every lifecycle edge is taken by an action or a consequence"
    ;; a move whose end is a variable takes every edge it matches, as verdict's `edge-report`
    {:scope     :global
     :key       :domain/edge-unenacted
     :offenders [?e]
     :rules     [[(domain-edge-taken ?e) (moves ?x ?e)]]
     :where     [(is ?d ::Domain) (is ?e Edge) (not (domain-edge-taken ?e))]})

  (law "every state a lifecycle does not end in has a move out"
    {:scope     :global
     :key       :domain/state-without-exit
     :offenders [?s]
     :rules     [[(domain-state-left ?s) (edge-from ?e ?s)]]
     :where     [(is ?s State) [?s :val/terminal false] (not (domain-state-left ?s))]})

  (law "every requirement is required by an action or an outcome, or stood for by a group that is"
    {:scope     :global
     :key       :domain/requirement-unused
     :offenders [?r]
     :rules     [[(domain-required ?r) (requires ?x ?r)]
                 [(domain-required ?r) (domain-required ?g) (groups ?g ?r)]]
     :where     [(is ?r ::Requirement) (not (domain-required ?r))]})

  (law "every obligation is owed by an actor who may take an action that discharges it"
    {:scope     :global
     :key       :domain/obligation-undischargeable
     :offenders [?o]
     :rules     [[(domain-dischargeable ?o) (owed-by ?o ?ac) (owes ?o ?a) (by-actor ?a ?ac)]]
     :where     [(is ?o ::Obligation) (not (domain-dischargeable ?o))]})

  (law "every multiplicity is well formed: at least 0 or 1, at most 1 or n, saying something, and only on a reference"
    ;; verdict's `multiplicity-problems`, and Lexicon's own shape checks beside them: a bound
    ;; read from source has not been through `lexicon.core/vocabulary`
    {:scope     :global
     :key       :domain/multiplicity-ill-formed
     :offenders [?a]
     :rules     [[(domain-ill-formed ?a) (is ?a Attribute) [?a :val/card-min ?x] [(not= ?x "0")] [(not= ?x "1")]]
                 [(domain-ill-formed ?a) (is ?a Attribute) [?a :val/card-max ?x] [(not= ?x "1")] [(not= ?x "n")]]
                 [(domain-ill-formed ?a) (is ?a Attribute) [?a :val/inverse-min ?x] [(not= ?x "0")] [(not= ?x "1")]]
                 [(domain-ill-formed ?a) (is ?a Attribute) [?a :val/inverse-max ?x] [(not= ?x "1")] [(not= ?x "n")]]
                 [(domain-ill-formed ?a) (is ?a Attribute) [?a :val/card-min "0"] [?a :val/card-max "n"]]
                 [(domain-ill-formed ?a) (is ?a Attribute) [?a :val/inverse-min "0"] [?a :val/inverse-max "n"]]
                 [(domain-ill-formed ?a) (is ?a Attribute) [?a :val/kind "ref"] [?a :val/card-min "0"] [?a :val/card-max "1"]]
                 [(domain-ill-formed ?a) (is ?a Attribute) [?a :val/kind "ref"] [?a :val/card-max "n"]]
                 [(domain-ill-formed ?a) (is ?a Attribute) [?a :val/card-max _] [?a :val/kind ?k] [(not= ?k "ref")] [(not= ?k "refs")]]
                 [(domain-ill-formed ?a) (is ?a Attribute) [?a :val/inverse-max _] [?a :val/kind ?k] [(not= ?k "ref")] [(not= ?k "refs")]]]
     :where     [(domain-ill-formed ?a)]})

  (law "every command an action or a consequence enacts is carried out by a method of the system"
    ;; the decider convention (`fukan.common.extraction.lexicon.decider`): a `defmethod` for the
    ;; command of a multimethod dispatching on `:command`
    {:scope     :global
     :key       :domain/command-unrealized
     :offenders [?a ?c]
     :rules     [[(domain-enacts ?a ?c) (is ?a ::Action) [?a :val/enacts ?c]]
                 [(domain-enacts ?a ?c) (is ?a ::Consequence) [?a :val/enacts ?c]]
                 [(domain-realized ?a) (realized-by ?a ?m)]]
     :where     [(domain-enacts ?a ?c) (not (domain-realized ?a))]}))

;; ── reading the declarations ────────────────────────────────────────────────

(defn- unquote* [x] (if (and (seq? x) (= 'quote (first x))) (second x) x))

(defn- def-value
  "The value of the top-level `def` named `nm` in `file`, its quote taken off, or nil."
  [file nm]
  (some (fn [form]
          (when (and (seq? form) (= 'def (first form)) (= nm (str (second form))))
            (unquote* (last form))))
        (:forms file)))

(defn- resolve-literal
  "`x` as the literal it stands for, read in `file`: a symbol is followed to its `def` (through
   `file-of`), a quote taken off; anything else as it is. Returns `[value file]`, the file the
   value was read in, since a name inside it resolves there."
  [file-of file x]
  (let [x (unquote* x)]
    (if (symbol? x)
      (let [[n nm] (source/qualify file x)
            f      (file-of n)
            v      (when f (def-value f nm))]
        (if (some? v)
          (resolve-literal file-of f v)
          (lx/unreadable file x (str "a domain declaration from a literal `def`, and `" x "` is none it can find"))))
      [x file])))

(defn- literal-items
  "The items of the vector `x` (a literal, or the name of one) as `[[item file] …]`, each item
   followed to its literal."
  [file-of file x]
  (when (some? x)
    (let [[v f] (resolve-literal file-of file x)]
      (when-not (vector? v)
        (lx/unreadable f x "a domain's behaviour, actors and scenarios as a literal vector"))
      (mapv #(resolve-literal file-of f %) v))))

(defn- domain-declarations
  "Every `lexicon.core/domain` call in `files`, as `{:name :file :call :behaviour [map …] :actors
   [map …] :scenarios [map …] :clock kw}`."
  [file-of files]
  (for [file files
        call (lx/calls-of "domain" file)
        :let [decl (nth call 2 nil)
              _    (when-not (map? decl)
                     (lx/unreadable file call "a domain's declarations from a literal map"))
              owner (some (fn [form]
                            (when (and (seq? form) (= 'def (first form)) (some #{call} (tree-seq lx/inside lx/inside form)))
                              (str (second form))))
                          (:forms file))
              maps (fn [k] (vec (for [[v f] (literal-items file-of file (get decl k))]
                                  (if (map? v) v (lx/unreadable f v (str "each of a domain's " (name k) " as a literal map"))))))]]
    {:name      (str (:ns file) "/" (or owner (str "@" (:line (meta call)))))
     :file      file
     :call      call
     :behaviour (maps :behaviour)
     :actors    (maps :actors)
     :scenarios (maps :scenarios)
     :clock     (get decl :clock)}))

;; ── what a declaration says ─────────────────────────────────────────────────
;; A condition is Datalog in Datomic's notation, carried unread by Lexicon. Read here only for the
;; words it names: an attribute in a pattern's attribute position, a query called as a rule.

(def ^:private joins '#{not and or})
(def ^:private joins-with-vars '#{not-join or-join})

(defn- lvar? [x] (and (symbol? x) (str/starts-with? (name x) "?")))

(defn- condition-words
  "The words the clauses `cs` name: `{:attributes #{kw} :queries #{sym}}` — the attribute of every
   data pattern `[e a v]`, the head of every rule call `(q …)`, through `not`, `or`, `and` and their
   `-join`s. A function expression (`[(f …) ?x]`) names neither."
  [cs]
  (letfn [(walk [acc c]
            (cond
              (vector? c) (if (seq? (first c))
                            acc
                            (let [a (second c)]
                              (cond-> acc (qualified-keyword? a) (update :attributes conj a))))
              (seq? c)    (let [h (first c)]
                            (cond
                              (joins h)           (reduce walk acc (rest c))
                              (joins-with-vars h) (reduce walk acc (drop 2 c))
                              (symbol? h)         (update acc :queries conj h)
                              :else               acc))
              :else acc))]
    (reduce walk {:attributes #{} :queries #{}} (when (sequential? cs) cs))))

(defn- effect-words
  "What the effects `es` write and read: `{:writes #{kw} :moves [[attribute from to] …] :reads
   {:attributes :queries}}`. `:set`/`:add`/`:remove`/`:retract` write their attribute, `:create`
   its attributes, `:move` its attribute along a move; `:for-each` and `:when` read their clauses
   and hold effects of their own."
  [es]
  (letfn [(walk [acc e]
            (if-not (vector? e)
              acc
              (let [[op & args] e]
                (case op
                  (:set :add :remove :retract) (cond-> acc (qualified-keyword? (second args)) (update :writes conj (second args)))
                  :move   (let [[_ a mv] args]
                            (-> acc (update :writes conj a)
                                (update :moves into (for [[f t] (if (set? mv) mv [mv])] [a f t]))))
                  :create (update acc :writes into (filter qualified-keyword? (keys (nth args 2 nil))))
                  (:for-each :when) (let [w (condition-words (first args))]
                                      (reduce walk (-> acc (update-in [:reads :attributes] into (:attributes w))
                                                       (update-in [:reads :queries] into (:queries w)))
                                              (rest args)))
                  acc))))]
    (reduce walk {:writes #{} :moves [] :reads {:attributes #{} :queries #{}}} (when (vector? es) es))))

(defn- moves-of
  "The moves `{?e {attribute [from to] | #{[from to] …}}}` as `[[attribute from to] …]`."
  [moves]
  (when (map? moves)
    (for [[_ am] moves :when (map? am), [a mv] am, [f t] (if (set? mv) mv [mv])] [a f t])))

(defn- requirement-calls [rs] (when (sequential? rs) (keep #(when (seq? %) (first %)) rs)))

;; ── the producer ────────────────────────────────────────────────────────────

(defn- action-id [k] (str "action:" (subs (str k) 1)))
(defn- consequence-id [k] (str "consequence:" (subs (str k) 1)))
(defn- obligation-id [k] (str "obligation:" (subs (str k) 1)))
(defn- invariant-id [k] (str "invariant:" (subs (str k) 1)))
(defn- query-id [s] (str "query:" s))
(defn- requirement-id [s] (str "requirement:" s))
(defn- actor-id [k] (str "actor:" (name k)))
(defn- scenario-id [s] (str "scenario:" s))
(defn- domain-id [n] (str "domain:" n))
(defn- word-name [k] (if (keyword? k) (subs (str k) 1) (str k)))

(defn- refs [rk card ids]
  (when-let [ids (seq (remove nil? ids))]
    {:rk rk :card card :targets (mapv sub/->Ref (sort (distinct ids)))}))

(defn- iv [tag nm doc scalars clauses]
  (sub/->InstanceValue tag nm doc (not-empty (into {} (remove (comp nil? val)) scalars))
                       (vec (remove nil? clauses)) false))

(defn- domain-roots
  "The roots of the domains `ds` over the vocabulary `decls` (`lx/read-declarations`), each
   command an action enacts realized by the method ids `realizers` answers for it."
  [{:keys [attributes facts entities views]} ds realizers]
  (let [lifecycle  (into {} (for [fs (vals facts), {:keys [key lifecycle]} fs :when lifecycle] [key lifecycle]))
        clocked?   (some :clock ds)
        items      (fn [k] (for [d ds, b (:behaviour d), x (get b k) :when (map? x)]
                             (assoc x ::entity (:lexicon/behaviour b))))
        queries    (set (map :name (items :lexicon/queries)))
        reqs       (set (map :name (items :lexicon/requirements)))
        actions    (cond-> (set (map :name (items :lexicon/actions))) clocked? (conj :time/passes))
        actors     (set (for [d ds, a (:actors d)] (:lexicon/actor a)))
        ;; the unresolved words, gathered as `[[kind word] mentioner-id]` while the roots are built
        unresolved (volatile! [])
        miss!      (fn [who kind word] (vswap! unresolved conj [[kind (word-name word)] who]) nil)
        resolved   (fn [who kind known id-of words]
                     (keep #(if (known %) (id-of %) (miss! who kind %)) (remove nil? words)))
        attr-ids   (fn [who ws] (resolved who "attribute" attributes lx/attribute-id ws))
        entity-ref (fn [who e] (when e (if (entities (name e)) [(lx/shape-id (name e))] (miss! who "entity" e))))
        ;; a move whose end is a variable takes every edge it matches, as verdict's `edge-report`,
        ;; and a move from a state to the same state takes the self-edge when one is declared. A
        ;; move matching no edge is along none the lifecycle declares — unless all it does is stay
        ;; where it is, which Lexicon's `move-problems` admits without an edge
        edges      (fn [who ms]
                     (mapcat (fn [[a f t]]
                               (when-let [lc (or (lifecycle a) (miss! who "lifecycle" a))]
                                 (let [fs (if (set? f) f #{f})]
                                   (or (seq (for [[ef et] (:edges lc)
                                                  :when (and (or (lvar? f) (contains? fs ef))
                                                             (or (lvar? t) (= t et)))]
                                              (lx/edge-id a ef et)))
                                       (when-not (and (not (lvar? f)) (not (lvar? t)) (= fs #{t}))
                                         (miss! who "edge" (str (word-name a) " " (pr-str f) " → " (pr-str t))))))))
                             ms))
        conditions (fn [who & cs]
                     (let [ws (map condition-words cs)]
                       [(refs :reads-attribute :many (attr-ids who (mapcat :attributes ws)))
                        (refs :calls-query :many (resolved who "query" queries query-id (mapcat :queries ws)))]))
        doing      (fn [who {:keys [where moves effects requires]}]
                     (let [e (effect-words effects)
                           w (condition-words where)]
                       [(refs :requires :many (resolved who "requirement" reqs requirement-id (requirement-calls requires)))
                        (refs :reads-attribute :many (attr-ids who (concat (:attributes w) (get-in e [:reads :attributes]))))
                        (refs :calls-query :many (resolved who "query" queries query-id (concat (:queries w) (get-in e [:reads :queries]))))
                        (refs :writes-attribute :many (attr-ids who (concat (:writes e) (map first (moves-of moves)))))
                        (refs :moves :many (edges who (concat (moves-of moves) (:moves e))))]))
        beside     (fn [who x] (refs :behaviour-of :optional (entity-ref who (::entity x))))
        enacts     (fn [x] (let [c (get-in x [:enacts :command])] (when (keyword? c) (name c))))
        realized   (fn [x] (let [c (get-in x [:enacts :command])]
                             (refs :realized-by :many (when (keyword? c) (sort (realizers c))))))
        roots
        (concat
         (for [d ds]
           [(domain-id (:name d))
            (iv ::Domain (:name d) nil nil
                [(refs :domain-clock :optional (when-let [c (:clock d)] (attr-ids (domain-id (:name d)) [c])))])])
         (for [x (items :lexicon/queries) :let [who (query-id (:name x))]]
           [who (iv ::Query (str (:name x)) (:doc x) nil
                    (into [(beside who x)] (apply conditions who (or (some-> (:where x) vector) (map :where (:cases x))))))])
         (for [x (items :lexicon/requirements) :let [who (requirement-id (:name x))]]
           [who (iv ::Requirement (str (:name x)) (:doc x)
                    {:val/refusal (some-> (:refusal x) word-name)}
                    (concat [(beside who x)
                             (refs :groups :many (resolved who "requirement" reqs requirement-id (:all x)))]
                            (conditions who (:holds x))))])
         (for [x (items :lexicon/actions) :let [who (action-id (:name x))]]
           [who (iv ::Action (word-name (:name x)) (:doc x)
                    {:val/enacts (enacts x) :val/refusal (some-> (:refusal x) word-name)}
                    (concat [(beside who x)
                             (refs :by-actor :many (resolved who "actor" actors actor-id (if (set? (:by x)) (:by x) [(:by x)])))
                             (refs :outcome :many (map-indexed (fn [i _] (str "outcome:" (word-name (:name x)) "#" i)) (:cases x)))
                             (realized x)]
                            (doing who x)))])
         (for [x (items :lexicon/actions), [i c] (map-indexed vector (:cases x))
               :let [who (str "outcome:" (word-name (:name x)) "#" i)]]
           [who (iv ::Outcome (str (:case c)) (:doc c) nil (doing who c))])
         (for [x (items :lexicon/consequences)
               :let [who (consequence-id (:name x))
                     [k _ a st] (:when x)]]
           [who (iv ::Consequence (word-name (:name x)) (:doc x) {:val/enacts (enacts x)}
                    (concat
                    [(beside who x)
                     (realized x)
                     (refs :listens-to :many
                           (case k
                             :completed (resolved who "action" actions action-id [(second (:when x))])
                             :becomes   (if-let [lc (lifecycle a)]
                                          (for [s (if (set? st) st #{st})]
                                            (if (contains? (set (:states lc)) s) (lx/state-id a s) (miss! who "state" (str (word-name a) " " (pr-str s)))))
                                          (miss! who "lifecycle" a))
                             :created   (entity-ref who (nth (:when x) 2 nil))
                             :passes    (attr-ids who [a])
                             (miss! who "trigger" (pr-str (:when x)))))]
                    (doing who (assoc x :effects (:then x)))))])
         (for [x (items :lexicon/obligations) :let [who (obligation-id (:name x))]]
           [who (iv ::Obligation (word-name (:name x)) (:doc x) nil
                    [(beside who x)
                     (refs :owed-by :optional (resolved who "actor" actors actor-id [(:actor x)]))
                     (refs :owes :many (resolved who "action" actions action-id (keep #(when (vector? %) (first %)) (:owes x))))
                     (first (conditions who (:whenever x)))
                     (second (conditions who (:whenever x)))])])
         (for [x (items :lexicon/invariants) :let [who (invariant-id (:name x))]]
           [who (iv ::Invariant (word-name (:name x)) (:doc x) {:val/system (some-> (:system x) word-name)}
                    (concat [(beside who x)
                             (refs :about-entity :optional (entity-ref who (second (:about x))))]
                            (conditions who (:violation x))))])
         (for [d ds, a (:actors d) :let [who (actor-id (:lexicon/actor a))]]
           [who (iv ::Actor (name (:lexicon/actor a)) (:doc a) nil
                    [(refs :sees :many (resolved who "view" views lx/view-id (:sees a)))
                     (refs :assumes :many (resolved who "action" actions action-id (keys (:assumes a))))])])
         (for [d ds, s (:scenarios d) :let [who (scenario-id (:lexicon/scenario s))]]
           [who (iv ::Scenario (str (:lexicon/scenario s)) (:doc s) nil
                    [(refs :exercises :set
                           (resolved who "action" (disj actions :time/passes) action-id
                                    (remove #{:time/passes} (keep #(when (vector? %) (first %)) (:steps s)))))])]))
        ;; built whole — every miss recorded — before the Unresolved roots are read off
        roots      (vec roots)]
    (concat
     roots
     (for [[[kind word] ws] (group-by first @unresolved)]
       [(str "unresolved:" kind " " word)
        (iv ::Unresolved (str kind " " word) nil {:val/word (str kind " " word)}
            [(refs :mentioned-by :many (map second ws))])]))))

(defn extract-roots
  "The Lexicon facts under `paths` — the vocabulary's (`lx/read-declarations`) and every declared
   domain's — as `{:roots [[id InstanceValue]…]}`. A project declaring no domain gets the
   vocabulary's alone. Two declarations of one name throw, naming it: a name has one owner.

   `code-roots` are the Clojure extractor's roots over the same `paths`: an action's command is
   realized by the methods among them (`decider/realizers`). The multimethods are looked for only
   when some declaration enacts a command."
  ([paths] (extract-roots paths nil))
  ([paths code-roots]
  (let [decls (lx/read-declarations paths)
        ds    (vec (domain-declarations (:file-of decls) (:files decls)))
        enact (some #(get-in % [:enacts :command])
                    (for [d ds, b (:behaviour d), k [:lexicon/actions :lexicon/consequences], x (get b k)] x))
        roots (vec (concat (domain-roots decls ds (if enact (decider/realizers paths code-roots) (constantly nil)))
                           (when enact (decider/fold-roots paths code-roots decls))))]
    (doseq [[id rs] (group-by first roots) :when (next rs)]
      (throw (ex-info (str "the domain declares " id " twice — a name has one owner") {:id id})))
    {:roots (into (:roots decls) roots)})))
