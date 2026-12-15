(ns fukan.common.extraction.lexicon
  "The LEXICON producer: a project's domain vocabulary, read out of its source into the model.

   Lexicon is a library a project declares its domain in — entities as Malli maps carrying a few
   `:lexicon/*` properties, and VIEWS, the selections of attributes one use requires. Those
   declarations are plain data sitting in source, so they are read as forms, never evaluated:
   nothing of the adopter's is loaded, which is the rule the Clojure extractor beside this one
   already keeps.

   What it adds to the model is facts and nothing else — a model producer adds facts, never
   rules or laws of its own making:

     a shape a vocabulary lists  → Entity, or Value for one with no identity
     each of its map entries     → Attribute  (stored / ref / many / derived, what it refers to,
                                               the value shapes it embeds)
     each name of a `views` call → View       (the attributes it selects, the namespace declaring it)
     a function naming a view    → ViewUse

   WHY A VIEW AND NOT A KEYWORD. An attribute's identity is its qualified keyword, and the obvious
   reading — every mention of `:group/name` in the codebase is a use of it — was measured on a
   real adopter and is wrong: of 1,977 mentions of vocabulary keywords, 1,234 sat in namespaces
   that never use Lexicon, older code whose keys merely coincide. Inside a declared view the
   keyword IS the attribute, by construction; anywhere else it is a guess. So a view is the only
   place this producer reads a use of an attribute from. A view's own name is another matter: it
   is no key of any data, so a mention of it in a function's body is that function asking for it.

   NOTHING IS CONFIGURED. There is one way to declare a vocabulary (`lexicon.core/vocabulary`
   over a literal vector of shapes) and one way to name a view (`lexicon.core/views` over a
   literal map), and both are calls of the library, recognisable through a file's `ns` form. A
   project wrapping the library in makers of its own is read as declaring nothing."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [fukan.canvas.core.structure :as s :refer [defstructure defrelation]]
            [fukan.canvas.core.substrate :as sub]
            [fukan.common.extraction.clojure.module :refer [Ns]]
            [fukan.common.extraction.core :as extraction]
            [fukan.common.typing.malli :refer [NamedType]]
            [fukan.cozo.query :as cq]))

;; ── the FACT vocabulary ──────────────────────────────────────────────────────

(defstructure Attribute
  "One attribute of a domain vocabulary: a qualified keyword with one meaning wherever it appears.
   Its name is the keyword without the colon (`group/name`).

   `:kind` is what the declaration says the attribute IS, in Lexicon's own words: `stored`
   state; a `ref` to one other entity, or `refs` to many (`:lexicon/ref` on a collection of ids);
   `many`, the inverse of a reference some other entity holds; or `derived` from attributes of
   the same entity or by a query of the domain (`:derived-by`). `:refers-to` is the entity on the
   other end of a `ref`, `refs` or `many`, and is absent for the other two. `:embeds` are the
   value shapes a stored attribute's schema nests: a shape with no identity passes under the
   name of the attribute holding it.

   A reference may carry its MULTIPLICITY (`:card-min`/`:card-max`, `:inverse-min`/`:inverse-max`),
   as the declaration wrote it; whether it is well formed is a domain law's to say
   (`fukan.common.extraction.lexicon.domain`), not this reading's. An enumerated attribute may
   carry a LIFECYCLE: its `:state`s, the values the lifecycle names, and its `:edge`s."
  {:kind        [:enum "stored" "ref" "refs" "many" "derived"]
   :refers-to   [:? Entity]           ; a same-ns forward reference
   :embeds      [:* Value]            ; the value shapes its schema nests
   :card-min    [:? :string]          ; its multiplicity, when it declares one: how many values one
   :card-max    [:? :string]          ;   entity holds (`:lexicon/card`) …
   :inverse-min [:? :string]          ; … and how many entities hold one target (`:lexicon/inverse`),
   :inverse-max [:? :string]          ;   each bound a natural number, or `n` for none
   :derived-by  [:? :string]          ; the domain's query it is derived by, by name
   :state       [:* State]            ; its lifecycle's states …
   :edge        [:* Edge]}            ; … and the moves between them
  (sub NamedType))                    ; a signature may name it: `:order/id` where one value passes

(defstructure State
  "One state of an attribute's lifecycle: one value of its enumeration the lifecycle names. Its
   name is the attribute's and the value's (`hold/status :waiting`). `:initial` whether a thing
   may start in it, `:terminal` whether its life may end there."
  {:initial  :boolean
   :terminal :boolean})

(defstructure Edge
  "One move an attribute's lifecycle declares, from one of its states to another (or to itself).
   Its name is the attribute's and the two values' (`hold/status :waiting → :ready`)."
  {:edge-from State
   :edge-to   State})

(defstructure Entity
  "One entity of a domain vocabulary — what MAY be known about a thing the domain names. It owns
   its attributes, and holds as `:part` the entities that declare it their parent.

   `:part` is stated on the container although the source states it on the member
   (`:lexicon/parent true`, on the member's reference to its container): ownership is the
   owner's to hold here, as it is for a Module and its members, and one direction is what lets a
   drawing nest by it."
  {:attribute [:* Attribute]
   :part      [:* Entity]})

(defstructure Value
  "One value shape of a domain vocabulary: attributes with no identity of their own (an address,
   a ledger line). Nothing refers to it; it is contained by being nested in an attribute, which
   `:embeds` it."
  {:attribute [:* Attribute]})

(defstructure Vocabulary
  "One vocabulary: the language of ONE domain — a business, or how a request is handled — as
   the shapes it declares. Its name is the one it was given (`shop`), or the var holding it
   when it was given none. `:draws-on` are the vocabularies it uses: the ones whose entities
   its own shapes may refer to. A shape has one vocabulary; a name has one owner."
  {:declares-shape [:* Entity Value]
   :draws-on       [:* Vocabulary]})

(defstructure View
  "One declared view: the attributes ONE USE of the vocabulary requires, and the namespace that
   declares it — or, for a view a library on the classpath declares, the vocabulary it is a view
   of: the library's words enter the model and its code does not, so it has no namespace node.
   Its name is the qualified keyword it is declared under, without the colon
   (`checkout/receipt`) — its whole identity, as an attribute's is, so two uses may each have a
   `summary`. A view declared with no name (`lexicon.core/view`, held in a var or spliced into
   another) is not in the model: nothing outside its scope could name it.

   `:selects` holds every vocabulary attribute the declaration mentions — what it reads out, and
   what a condition inside it (a `:where`, a `:holds`) reads to decide. Both are things the use
   depends on, and telling them apart is the library's business, not a structural reading's. A
   view built from something other than a literal selection selects nothing here; it is still
   emitted, since a view nobody could read is worth seeing as one."
  {:selects     [:set Attribute]
   :declared-in [{} Ns Vocabulary]}
  (sub NamedType))                    ; a signature may name it: `:checkout/receipt` where a shape passes

(defstructure ViewUse
  "One function naming one view in its body (the view's keyword) — where code actually ASKS for a shape, as against
   where the shape is declared or what a signature says of it. The function is held by its
   namespace and its NAME rather than pointed at: what the source calls a function (a macro
   that defines one, a form the Clojure extractor does not count) need not be one in the model,
   and a use by something the model lacks is then simply a use nothing answers to."
  {:use-of     View
   :use-within Ns
   :use-by     :string})

;; ── derived readings, at domain altitude ─────────────────────────────────────

(defrelation :entity-references
  "?e holds a reference to ?f, in either spelling: a `ref` attribute of ?e naming ?f, or a `many`
   attribute of ?e whose members are ?f. The domain's own graph, with containment a part of it."
  [?e ?f]
  [(attribute ?e ?a) (refers-to ?a ?f)])

(defrelation :view-reads
  "View ?v selects at least one attribute of ?e, an entity or a value shape."
  [?v ?e]
  [(selects ?v ?a) (attribute ?e ?a)])

(defrelation :ns-reads
  "Namespace ?ns (or, for a library's view, its vocabulary) declares a view reading entity ?e —
   where the domain's language meets the code's structure. Read against where namespaces sit (a
   Region, a Band, a Module), it is the context map: which part of the system depends on knowing
   which part of the domain."
  [?ns ?e]
  [(declared-in ?v ?ns) (view-reads ?v ?e)])

;; ── which language is spoken where ───────────────────────────────────────────

(defrelation :word-of
  "Attribute ?a is a word of vocabulary ?voc: an attribute of a shape it declares."
  [?a ?voc]
  [(declares-shape ?voc ?s) (attribute ?s ?a)])

;; ── what a function actually reads ───────────────────────────────────────────

(defrelation :fn-uses
  "Function ?f names view ?v in its body."
  [?f ?v]
  [(use-of ?u ?v) (use-within ?u ?ns) [?u :val/use-by ?n] (child ?ns ?f) [?f :entity/name ?n]])

(defrelation :fn-reads
  "Function ?f itself reads entity ?e: it names a view selecting one of ?e's attributes."
  [?f ?e]
  [(fn-uses ?f ?v) (view-reads ?v ?e)])

;; The step leads with the recursive call on purpose: the functions reading anything themselves
;; are few, and walking the call graph BACKWARD from them touches only their callers. Stated
;; forward (`calls+` then `fn-reads`) it closes the whole call graph first.
(defrelation :reaches-entity
  "Function ?f reads entity ?e itself, or calls — at any depth — a function that does. A
   function's footprint in the domain."
  [?f ?e]
  [(fn-reads ?f ?e)]
  [(reaches-entity ?g ?e) (calls ?f ?g)])

;; ── signatures written in the domain's language ──────────────────────────────
;; A signature may NAME an attribute (`:order/id`, where one value passes) or a view
;; (`:checkout/receipt`, where a shape does), on the design side and in the code alike — the same expression at both
;; altitudes, so the ordinary signature law already compares them. These read what such a
;; signature says in the domain's terms. They hold of an authored Operation and of an extracted
;; function without telling the two apart: both carry a `:signature`.

(defrelation :speaks-of
  "Schema ?sch is about attribute ?a: it names it, names a view selecting it, or is built —
   a collection, an optional, a union, a map's field, a function's parameter: any part, at
   any depth (the dialect's `schema-part`) — from a schema that does."
  [?sch ?a]
  [(names-type ?sch ?a) (is ?a ::Attribute)]
  [(names-type ?sch ?v) (selects ?v ?a)]
  [(schema-part+ ?sch ?c) (names-type ?c ?a) (is ?a ::Attribute)]
  [(schema-part+ ?sch ?c) (names-type ?c ?v) (selects ?v ?a)])

(defrelation :takes-attribute
  "?x's signature takes attribute ?a, at some parameter."
  [?x ?a]
  [(signature ?x ?sig) (signature-in ?sig ?t) (speaks-of ?t ?a)])

(defrelation :gives-attribute
  "?x's signature gives attribute ?a, in its result."
  [?x ?a]
  [(signature ?x ?sig) (signature-out ?sig ?t) (speaks-of ?t ?a)])

(defrelation :hands-to
  "?x gives the view ?v and ?y takes it: one shape, named at both ends. It says the two agree on
   a shape, not that one calls the other."
  [?x ?v ?y]
  [(signature ?x ?s1) (signature-out ?s1 ?t) (names-type ?t ?v) (is ?v ::View)
   (signature ?y ?s2) (signature-in ?s2 ?u) (names-type ?u ?v)])

(defrelation :speaks
  "?x's signature is written, in part, in vocabulary ?voc: it takes or gives one of its words.
   Something speaking two vocabularies stands where they meet."
  [?x ?voc]
  [(takes-attribute ?x ?a) (word-of ?a ?voc)]
  [(gives-attribute ?x ?a) (word-of ?a ?voc)])

;; ── finding the declarations ────────────────────────────────────────────────
;; Nothing is configured. A project declares its vocabulary with `lexicon.core/vocabulary` and
;; its views with `lexicon.core/views`, and a call of either is recognisable on sight: the head
;; resolves, through the file's own `ns` form, to the library.

(def ^:private library "lexicon.core")

(defn source-files
  "Every Clojure source file under `root`."
  [root]
  (->> (file-seq (io/file root))
       (filter #(and (.isFile ^java.io.File %)
                     (re-find #"\.cljc?$" (.getName ^java.io.File %))))))

(defn- ns-form [forms]
  (some #(when (and (seq? %) (= 'ns (first %)) (symbol? (second %))) %) forms))

(defn- require-map
  "What the symbols of a file's `ns` form resolve to: `{:alias {a ns} :refer {sym ns}}`, from its
   `:require` libspecs. Prefix lists are not followed — a spelling long out of use, and missing
   one costs a declaration, never invents one."
  [ns-form]
  (let [specs (->> ns-form
                   (filter #(and (seq? %) (= :require (first %))))
                   (mapcat rest)
                   (filter #(and (vector? %) (symbol? (first %)))))]
    (reduce (fn [m [lib & opts]]
              (let [{:keys [as refer]} (apply hash-map (if (even? (count opts)) opts (butlast opts)))]
                (cond-> m
                  (symbol? as)        (assoc-in [:alias as] lib)
                  (sequential? refer) (update :refer into (map (fn [r] [r lib])) refer))))
            {:alias {} :refer {}}
            specs)))

(defn read-file
  "The source file `f` as `{:path :forms :ns :requires}`, or nil when it will not read or
   declares no namespace."
  [f]
  (when-let [forms (extraction/read-forms (str f))]
    (when-let [nsf (ns-form forms)]
      {:path (str f) :forms forms :ns (second nsf) :requires (require-map nsf)})))

(defn qualify
  "What symbol `sym` names in `file`, as `[namespace name]` strings: through an alias, a referred
   name, or the file's own namespace."
  [{:keys [requires ns]} sym]
  (when (symbol? sym)
    (if-let [a (namespace sym)]
      [(str (get (:alias requires) (symbol a) a)) (name sym)]
      [(str (get (:refer requires) sym ns)) (name sym)])))

(defn inside
  "What a walk of read source descends into — the wrappers a permissive read leaves in place of a
   reader conditional or a tagged literal are not collections, and carry what they wrap on `:form`."
  [form]
  (cond
    (reader-conditional? form) [(:form form)]
    (tagged-literal? form)     [(:form form)]
    (coll? form)               (seq form)))

(defn calls-of
  "Every call in `file` of the library's function named `target`. The function passed as a
   value declares nothing anybody can read here, and is not a call."
  [target file]
  (->> (tree-seq inside inside (:forms file))
       (filter #(and (seq? %) (= [library target] (qualify file (first %)))))))

(defn unreadable
  "Throw: the Lexicon producer cannot read `call` in `file` as `what` — what it recognises but
   cannot read as a literal is refused, never left out."
  [file call what]
  (throw (ex-info (str "the Lexicon producer reads " what " — " (:path file) ":" (:line (meta call))
                       " gives " (pr-str call))
                  {:file (:path file) :form call})))

;; ── reading the vocabulary ───────────────────────────────────────────────────

(defn ns-file
  "The source of the namespace named `n`, by the path a namespace has: a file under `paths`,
   or failing that a resource on the classpath — which is where a LIBRARY's vocabulary is, when
   a project uses one. It is read as forms like any other and never loaded."
  [paths n]
  (let [rel (-> n (str/replace "." "/") (str/replace "-" "_"))]
    (or (first (for [p paths, ext [".clj" ".cljc"]
                     :let [f (io/file p (str rel ext))]
                     :when (.isFile f)]
                 f))
        (some #(io/resource (str rel %)) [".clj" ".cljc"]))))

(defn- sibling-file
  "The source of the namespace named `n` beside a FILE among `paths`, under the source root that
   file sits in: a reading scoped to the files a change touched names those files, and a
   vocabulary in one of them lists shapes declared in namespaces it did not touch. The root is
   whichever ancestor directory holds `n` by its path, so nothing about the file's own namespace
   is assumed."
  [paths n]
  (let [rel (-> n (str/replace "." "/") (str/replace "-" "_"))]
    (first (for [p paths
                 :let [f (io/file p)]
                 :when (.isFile f)
                 dir (take-while some? (iterate #(.getParentFile ^java.io.File %) (.getParentFile (.getAbsoluteFile f))))
                 ext [".clj" ".cljc"]
                 :let [g (io/file dir (str rel ext))]
                 :when (.isFile g)]
             g))))

(defn- vocabulary-declarations
  "The vocabularies `file` declares, one per `vocabulary` call: `{:id :var :name :listed :uses
   :file :call}`. `:id` is the call's own identity — its file and its place among the file's
   calls — since one var may hold several. `:var` is the top-level var the call sits in, as
   `[namespace name]`, which is how another vocabulary's `:uses` names it."
  [file]
  (map-indexed
   (fn [i d] (assoc d :id [(:path file) i]))
   (for [form (:forms file)
         :let [bound (when (and (seq? form) (= 'def (first form)) (symbol? (second form)))
                       (str (second form)))]
         call (->> (tree-seq inside inside form)
                   (filter #(and (seq? %) (= [library "vocabulary"] (qualify file (first %))))))
         :let [listed (second call)
               opts   (nth call 2 nil)
               _      (when-not (and (vector? listed) (every? symbol? listed))
                        (unreadable file call "a vocabulary from a literal vector of shape names"))
               _      (when-not (or (nil? opts)
                                    (and (map? opts)
                                         (or (nil? (:name opts)) (keyword? (:name opts)))
                                         (or (nil? (:uses opts))
                                             (and (vector? (:uses opts)) (every? symbol? (:uses opts))))))
                        (unreadable file call "a vocabulary's options from a literal map, `:uses` a vector of names"))
               var    [(str (:ns file)) (or bound (str "@" (:line (meta call))))]]]
     {:var    var
      :name   (if-let [n (:name opts)] (subs (str n) 1) (str/join "/" var))
      :listed listed
      :uses   (vec (:uses opts))
      :file   file
      :call   call})))

(defn- shape-declaration
  "The `def` named `sym-name` in `file`, read as an entity or value shape — `{:shape :value? :doc
   :entries :file :var}` — or nil when it is no literal `[:map …]`. A shape is named by the one
   namespace its keys share; whether that holds, and everything else Lexicon demands of a
   vocabulary, is Lexicon's check to make when the project loads, and is not repeated here."
  [file sym-name]
  (some (fn [form]
          (when (and (seq? form) (= 'def (first form)) (= sym-name (str (second form))))
            (let [body (last form)]
              (when (and (vector? body) (= :map (first body)))
                (let [props   (when (map? (second body)) (second body))
                      entries (filter #(and (vector? %) (keyword? (first %))) (rest body))]
                  (when-let [n (some-> (first entries) first namespace)]
                    {:shape   n
                     :value?  (contains? props :lexicon/value)
                     :doc     (when (and (= 4 (count form)) (string? (nth form 2))) (nth form 2))
                     :entries entries
                     :props   props
                     :file    file
                     :var     [(str (:ns file)) sym-name]}))))))
        (:forms file)))

(def ^:private collections
  "The Malli collections a stored reference to many is spelled with (`:lexicon/ref` on one)."
  #{:set :vector :sequential})

(defn- bound [b] (if (= :n b) "n" (str b)))

(defn- lifecycle-fact
  "A lifecycle `{:initial #{..} :edges {from #{to ..}} :terminal #{..}}` as `{:states [value ..]
   :initial #{..} :terminal #{..} :edges [[from to] ..]}`. Its states are the values it names:
   initial, terminal, and every end of an edge. Nil for anything not a literal map."
  [lc]
  (when (map? lc)
    (let [{:keys [initial edges terminal]} lc
          edges (when (map? edges) (for [[f ts] edges, t (if (coll? ts) ts [ts])] [f t]))]
      {:initial  (set (when (coll? initial) initial))
       :terminal (set (when (coll? terminal) terminal))
       :edges    (vec (distinct edges))
       :states   (vec (distinct (concat (when (coll? initial) initial) (map first edges) (map second edges)
                                        (when (coll? terminal) terminal))))})))

(defn- attribute-fact
  "One map entry `[k props? schema]` as `{:key :kind :target :parent? :embeds :multiplicity
   :lifecycle :derived-by}`. `:target` is the entity a `ref` or `refs` names, or the one a `many`
   reaches — the namespace of the reference it inverts. `:embeds` are the value shapes its schema
   nests: the shapes of `shape-of` (var → shape name) the schema names."
  [shape-of file [k & more]]
  (let [props   (when (map? (first more)) (first more))
        schema  (last more)
        ref     (:lexicon/ref props)
        many    (:lexicon/many props)
        derived (:lexicon/derived props)
        refs?   (and ref (vector? schema) (collections (first schema)))
        {card :lexicon/card inverse :lexicon/inverse} props]
    (cond-> {:key k
             :props props
             :kind (cond refs? "refs" ref "ref" many "many" derived "derived" :else "stored")
             :embeds (->> (tree-seq inside inside schema)
                          (keep #(shape-of (qualify file %)))
                          distinct sort vec)}
      ref                       (assoc :target (name ref))
      (qualified-keyword? many) (assoc :target (namespace many))
      (and ref (:lexicon/parent props)) (assoc :parent? true)
      (symbol? derived)         (assoc :derived-by (str derived))
      (and (vector? card) (= 2 (count card)))
      (assoc-in [:multiplicity :val/card-min] (bound (first card)))
      (and (vector? card) (= 2 (count card)))
      (assoc-in [:multiplicity :val/card-max] (bound (second card)))
      (and (vector? inverse) (= 2 (count inverse)))
      (assoc-in [:multiplicity :val/inverse-min] (bound (first inverse)))
      (and (vector? inverse) (= 2 (count inverse)))
      (assoc-in [:multiplicity :val/inverse-max] (bound (second inverse)))
      (:lexicon/lifecycle props) (assoc :lifecycle (lifecycle-fact (:lexicon/lifecycle props))))))

(defn attribute-id
  "The id of the Attribute node for the attribute keyword `k`."
  [k] (str k))
(defn shape-id
  "The id of the Entity or Value node of the shape named `n` (`\"order\"`)."
  [n] (str ":" n))
(defn state-id
  "The id of the State node for value `v` of the lifecycle of attribute `k`."
  [k v] (str "state:" (subs (str k) 1) "=" (pr-str v)))
(defn edge-id
  "The id of the Edge node from value `f` to value `t` of the lifecycle of attribute `k`."
  [k f t] (str "edge:" (subs (str k) 1) ":" (pr-str f) "->" (pr-str t)))
(defn view-id
  "The id of the View node declared under the keyword `k`."
  [k] (str "view" k))
(defn- vocabulary-id [n] (str "vocabulary:" n))

(defn- vocabulary-roots
  "The Entity, Value and Attribute roots of the shape declarations `decls`, and the set of
   attribute keywords they declare. A reference to an entity the vocabulary does not declare
   keeps its kind and loses its target: the model has no node to point it at, and Lexicon's own
   check refuses such a vocabulary before any code runs."
  [decls]
  (let [shape-of (into {} (map (juxt :var :shape)) decls)
        entity?  (set (map :shape (remove :value? decls)))
        value?   (set (map :shape (filter :value? decls)))
        facts    (into {} (map (fn [d] [(:shape d) (mapv #(attribute-fact shape-of (:file d) %)
                                                        (:entries d))]))
                       decls)
        parts    (reduce (fn [m [e fs]]
                           (reduce (fn [m {:keys [parent? target]}]
                                     (if (and parent? (entity? target))
                                       (update m target (fnil conj []) e)
                                       m))
                                   m fs))
                         {} facts)]
    {:attributes (set (mapcat #(map :key %) (vals facts)))
     :roots
     (concat
      (for [{:keys [shape doc value?]} decls]
        [(shape-id shape)
         (sub/->InstanceValue
          (if value? ::Value ::Entity) shape doc nil
          (cond-> [{:rk :attribute :card :many
                    :targets (mapv (comp sub/->Ref attribute-id :key) (facts shape))}]
            (seq (parts shape))
            (conj {:rk :part :card :many
                   :targets (mapv (comp sub/->Ref shape-id) (sort (distinct (parts shape))))}))
          false)])
      (for [fs (vals facts), {:keys [key kind target embeds multiplicity derived-by lifecycle]} fs]
        [(attribute-id key)
         (sub/->InstanceValue
          ::Attribute (subs (str key) 1) nil
          (cond-> (merge {:val/kind kind} multiplicity)
            derived-by (assoc :val/derived-by derived-by))
          (cond-> []
            (entity? target)
            (conj {:rk :refers-to :card :optional :targets [(sub/->Ref (shape-id target))]})
            (seq (filter value? embeds))
            (conj {:rk :embeds :card :many
                   :targets (mapv (comp sub/->Ref shape-id) (filter value? embeds))})
            (seq (:states lifecycle))
            (conj {:rk :state :card :many
                   :targets (mapv #(sub/->Ref (state-id key %)) (:states lifecycle))})
            (seq (:edges lifecycle))
            (conj {:rk :edge :card :many
                   :targets (mapv (fn [[f t]] (sub/->Ref (edge-id key f t))) (:edges lifecycle))}))
          false)])
      (for [fs (vals facts), {:keys [key lifecycle]} fs, v (:states lifecycle)]
        [(state-id key v)
         (sub/->InstanceValue
          ::State (str (subs (str key) 1) " " (pr-str v)) nil
          {:val/initial (contains? (:initial lifecycle) v) :val/terminal (contains? (:terminal lifecycle) v)}
          [] false)])
      (for [fs (vals facts), {:keys [key lifecycle]} fs, [f t] (:edges lifecycle)]
        [(edge-id key f t)
         (sub/->InstanceValue
          ::Edge (str (subs (str key) 1) " " (pr-str f) " → " (pr-str t)) nil nil
          [{:rk :edge-from :card :one :targets [(sub/->Ref (state-id key f))]}
           {:rk :edge-to :card :one :targets [(sub/->Ref (state-id key t))]}]
          false)]))
     :facts facts}))

;; ── reading the views ────────────────────────────────────────────────────────

(defn- view-roots
  "The View roots `file` declares: one per name of each `views` call's map. The attributes a
   view selects are the vocabulary keywords its selection mentions — a selection that is not a
   literal (a var, a call building one) selects nothing here, and the view is still emitted.
   `declared-in` gives, for the file and the call, the id of the node the view is declared in."
  [attributes declared-in file]
  (for [call (calls-of "views" file)
        :let [named (nth call 2 nil)
              home  (declared-in file call)
              _     (when-not (map? named)
                      (unreadable file call "named views from a literal map of name to selection"))]
        [k selection] named
        :when (qualified-keyword? k)]
    ^{:at (str (:path file) ":" (:line (meta call)))}
    [(view-id k)
     (sub/->InstanceValue
      ::View (subs (str k) 1) nil nil
      [{:rk :selects :card :set
        :targets (->> (tree-seq inside inside selection)
                      (filter #(and (keyword? %) (attributes %)))
                      distinct (sort-by str) (mapv (comp sub/->Ref attribute-id)))}
       {:rk :declared-in :card :one :targets [(sub/->Ref home)]}]
      false)]))

(defn- function-body
  "The body forms of a top-level function definition `form`, every arity's: what is left once
   the name, docstring, attribute map, parameter vectors and inline `:-` annotations are set
   aside. A view named in any of those is the function's SIGNATURE speaking, not its body."
  [form]
  (let [skip    (fn [xs] (drop-while #(or (string? %) (map? %)) xs))
        typed   (fn [xs] (if (= :- (first xs)) (drop 2 xs) xs))
        more    (-> (drop 2 form) skip typed skip)
        arities (if (vector? (first more)) [more] (filter seq? more))]
    (mapcat (fn [[_params & body]] (typed body)) arities)))

(defn- use-roots
  "The ViewUse roots of `file`: per top-level function, each of the `views` (their names, as
   keywords) its body mentions."
  [views file]
  (for [form (:forms file)
        :when (and (seq? form) (symbol? (first form)) (symbol? (second form))
                   (str/starts-with? (name (first form)) "defn"))
        :let  [fname (str (second form))]
        k     (->> (tree-seq inside inside (function-body form))
                   (filter #(and (keyword? %) (views %)))
                   distinct)]
    [(str "use:" (:ns file) "/" fname ">" k)
     (sub/->InstanceValue
      ::ViewUse (str fname ">" (subs (str k) 1)) nil {:val/use-by fname}
      [{:rk :use-of     :card :one :targets [(sub/->Ref (view-id k))]}
       {:rk :use-within :card :one :targets [(sub/->Ref (str (:ns file)))]}]
      false)]))

;; ── the producer ─────────────────────────────────────────────────────────────

(declare read-declarations)

(defn extract-roots
  "The Lexicon FACTS under `paths`, as `{:roots [[id InstanceValue]…]}` — none for a project that
   does not use the library. `read-declarations` is the same reading with what it read kept beside
   the roots, for a reader building on it (the domain's behaviour, `lexicon.domain`)."
  [paths]
  (select-keys (read-declarations paths) [:roots]))

(defn read-declarations
  "The Lexicon facts under `paths` and what they were read from: `{:roots [[id InstanceValue]…]
   :files [file …] :attributes #{keyword} :entities #{shape-name} :facts {shape-name [attribute
   fact …]} :views #{keyword} :file-of (fn [ns-name] file)}` — `:files` every file holding
   vocabulary declarations (the project's, and a used library's), `:file-of` the file of a
   namespace, under `paths` or on the classpath. Its views point at namespaces by name, so these
   roots are merged with the Clojure extractor's over the same paths (`fukan.infra.model` does
   that).

   Only files that could hold a declaration are read: one whose text names the library, then
   the namespaces a vocabulary lists its shapes from, then the namespace of each vocabulary one
   of them `:uses` (under `paths` or on the classpath — a library's words are part of what a
   project's signatures are written in; every vocabulary and view that file declares is read
   with it, and a library's views are read there and nowhere else), then — for the uses — one
   whose text names a declared view. What cannot be read THROWS rather than being left out: a
   vocabulary listed some other way than as a literal vector of names, a name that is no
   literal `[:map …]`, a `views` call whose map is not a literal, a used vocabulary that cannot
   be found or whose var holds more than one, a shape or a view name two declarations share. A
   shape missing from the model would make every view of it read as selecting nothing, and
   nothing would say why; and Lexicon's own rule is that a declaration is a literal form
   readable without loading the code."
  [paths]
  (let [sources  (vec (mapcat source-files paths))
        text     (memoize (fn [f] (slurp f)))
        read     (memoize (fn [f] (read-file f)))
        files    (for [f sources :when (str/includes? (text f) library)]
                   (or (read f)
                       (throw (ex-info (str "the Lexicon producer could not read " f)
                                       {:unreadable (str f)}))))
        by-ns    (into {} (map (juxt (comp str :ns) identity)) files)
        ;; a namespace not under `paths` is a resource on the classpath, and marked as one: the
        ;; model holds no namespace node for it, since its code is not extracted
        file-of  (memoize (fn [n] (or (by-ns n)
                                      (when-let [f (ns-file paths n)]
                                        (cond-> (read f)
                                          (not (instance? java.io.File f)) (some-> (assoc :classpath? true))))
                                      ;; beside a file `paths` names: its code is not extracted
                                      ;; either, so it is marked as a classpath one is
                                      (some-> (sibling-file paths n) read (assoc :classpath? true)))))
        ;; the declarations a var holds — one var may hold several calls, each its own vocabulary
        held     (fn [v] (when v (filter #(= v (:var %)) (some-> (file-of (first v)) vocabulary-declarations))))
        used     (fn [file call sym]
                   (let [ds (held (qualify file sym))]
                     (if (= 1 (count ds))
                       (first ds)
                       (unreadable file call
                                   (str "each used vocabulary from a var holding exactly one, and `"
                                        sym "` holds " (count ds))))))
        ;; the files holding the words: those under `paths`, then — to a fixpoint — the file of each
        ;; vocabulary one of theirs uses. A FILE is what is followed, so every vocabulary and every
        ;; view a reached file declares enters the model together, the used one or not: the views
        ;; are read from these same files, and none of them can name a vocabulary left out
        holders  (loop [found (into {} (map (juxt :path identity)) files)
                        todo  (vals found)]
                   (if-let [f (first todo)]
                     (let [wanted (->> (for [v (vocabulary-declarations f), sym (:uses v)]
                                         (:file (used f (:call v) sym)))
                                       (remove #(found (:path %)))
                                       (map (juxt :path identity))
                                       (into {}) vals)]
                       (recur (into found (map (juxt :path identity)) wanted)
                              (concat (rest todo) wanted)))
                     (vals found)))
        ;; keyed by each call's own identity, so no two calls fold into one before ownership is checked
        vocabs   (into {} (map (juxt :id identity)) (mapcat vocabulary-declarations holders))
        shapes   (fn [v]
                   (for [sym (:listed v)
                         :let [[n nm] (qualify (:file v) sym)]]
                     (or (some-> (file-of n) (shape-declaration nm))
                         (unreadable (:file v) (:call v)
                                     (str "each shape from a literal `[:map …]` in a def, and `"
                                          sym "` is none it can find")))))
        spell    (fn [v] (str (str/join "/" (:var v)) " (" (:path (:file v)) ":" (:line (meta (:call v))) ")"))
        _        (doseq [[n vs] (group-by :name (vals vocabs)) :when (next vs)]
                   (throw (ex-info (str "the vocabulary " n " is declared twice, by "
                                        (str/join " and " (map spell vs))
                                        " — a name has one owner")
                                   {:vocabulary n :declarations (mapv :var vs)})))
        declared (into {} (map (fn [v] [(:id v) (vec (shapes v))])) (vals vocabs))
        ;; one owner per shape name, however the second claim is spelled: two vocabularies listing
        ;; the same var claim it as surely as two vars sharing a key namespace do
        _        (doseq [[shape ds] (group-by :shape (for [v (vals vocabs), d (declared (:id v))]
                                                      (assoc d :by (:name v))))
                         :when (next ds)]
                   (throw (ex-info (str "the shape " shape " is declared twice, "
                                        (str/join " and " (map #(str "by vocabulary " (:by %) " listing "
                                                                     (str/join "/" (:var %)))
                                                               ds))
                                        " — a name has one owner")
                                   {:shape shape :declarations (mapv #(select-keys % [:by :var]) ds)})))
        decls    (mapcat val declared)
        {:keys [attributes roots facts]} (vocabulary-roots decls)
        owned    (for [v (vals vocabs)]
                   [(vocabulary-id (:name v))
                    (sub/->InstanceValue
                     ::Vocabulary (:name v) nil nil
                     (cond-> [{:rk :declares-shape :card :many
                               :targets (mapv (comp sub/->Ref shape-id :shape) (declared (:id v)))}]
                       (seq (:uses v))
                       (conj {:rk :draws-on :card :many
                              :targets (mapv #(sub/->Ref (vocabulary-id (:name (used (:file v) (:call v) %))))
                                             (:uses v))}))
                     false)])
        ;; a view is declared in its namespace — or, read from a library on the classpath, whose
        ;; namespace the model does not hold, in the vocabulary it is a view of
        declared-in (fn [file call]
                      (if (:classpath? file)
                        (vocabulary-id (:name (used file call (second call))))
                        (str (:ns file))))
        views    (vec (mapcat #(view-roots attributes declared-in %) holders))
        ;; one owner per view name too: two declarations of one view keyword are a collision, never
        ;; two roots of one id for assembly to merge
        _        (doseq [[id vs] (group-by first views) :when (next vs)]
                   (throw (ex-info (str "the view " (subs id 5) " is declared twice, at "
                                        (str/join " and " (map (comp :at meta) vs))
                                        " — a name has one owner")
                                   {:view (subs id 5) :declarations (mapv (comp :at meta) vs)})))
        names    (set (map (fn [[_ iv]] (keyword (:name iv))) views))
        spelled  (map str names)
        users    (when (seq names)
                   (for [f sources
                         :when (some #(str/includes? (text f) %) spelled)
                         :let  [file (read f)]
                         :when file]
                     file))]
    {:roots      (vec (concat roots owned views (mapcat #(use-roots names %) users)))
     :files      (vec holders)
     :attributes attributes
     :facts      facts
     :shape-props (into {} (map (juxt :shape :props)) decls)
     :entities   (set (map :shape (remove :value? decls)))
     :views      names
     :file-of    file-of}))

;; ── readings ─────────────────────────────────────────────────────────────────

(defn domain-map
  "The domain as the vocabulary declares it: `{:entities #{name} :parts #{[container member]}
   :references #{[from to]}}`, references including the containing ones."
  [db]
  (let [rules (s/vocab-rules)]
    {:entities   (set (cq/q '[:find [?n ...] :in $ % :where (is ?e ::Entity) [?e :entity/name ?n]]
                            db rules))
     :parts      (set (cq/q '[:find ?cn ?mn :in $ %
                              :where (part ?c ?m) [?c :entity/name ?cn] [?m :entity/name ?mn]]
                            db rules))
     :references (set (cq/q '[:find ?en ?fn :in $ %
                              :where (entity-references ?e ?f)
                                     [?e :entity/name ?en] [?f :entity/name ?fn]]
                            db rules))}))

(defn context-map
  "Which namespaces declare views reading which entities, as a set of `[namespace entity]` name
   pairs — a view a library on the classpath declares is counted under its vocabulary's name.
   Grouped by whatever a project groups its namespaces by, it is that project's context map — derived, with nothing authored to keep in step."
  [db]
  (set (cq/q '[:find ?nn ?en :in $ %
               :where (ns-reads ?ns ?e) [?ns :entity/name ?nn] [?e :entity/name ?en]]
             db (s/vocab-rules))))

(defn footprint
  "Which namespaces hold a function REACHING which entity — reading it through a view, itself or
   through what it calls — as a set of `[namespace entity]` name pairs. `context-map` says where
   the domain's words are written down; this says how far they travel."
  [db]
  (set (cq/q '[:find ?nn ?en :in $ %
               :where (reaches-entity ?f ?e) (child ?ns ?f) (is ?ns :fukan.common.extraction.clojure.module/Ns)
                      [?ns :entity/name ?nn] [?e :entity/name ?en]]
             db (s/vocab-rules))))

(defn unread-claims
  "Functions whose signature GIVES an attribute of an entity they neither reach nor are handed
   any attribute of, nor reach anything referring to, as a set of `[namespace function entity]`
   name triples: the signature says the function knows something of the entity, and nothing it
   reads or takes says how. A reading, not a law — a function may build a value from nothing
   (a constructor does)."
  [db]
  (set (cq/q '[:find ?nn ?fn ?en :in $ %
               :where (gives-attribute ?f ?a) (attribute ?e ?a) (child ?ns ?f) (is ?ns :fukan.common.extraction.clojure.module/Ns)
                      (not (reaches-entity ?f ?e))
                      (not-join [?f ?e] (takes-attribute ?f ?b) (attribute ?e ?b))
                      (not-join [?f ?e] (reaches-entity ?f ?g) (entity-references ?g ?e))
                      [?ns :entity/name ?nn] [?f :entity/name ?fn] [?e :entity/name ?en]]
             db (s/vocab-rules))))

(defn attribute-readers
  "The views selecting the attribute named `attribute` (`\"group/name\"`), as a set of
   `[namespace view]` name pairs — where one piece of the domain's knowledge is asked for. A
   library's view is held under its vocabulary's name, as in `context-map`."
  [db attribute]
  (set (cq/q '[:find ?nn ?vn :in $ % ?an
               :where (is ?a ::Attribute) [?a :entity/name ?an]
                      (selects ?v ?a) (declared-in ?v ?ns)
                      [?v :entity/name ?vn] [?ns :entity/name ?nn]]
             db (s/vocab-rules) attribute)))

(defn languages
  "Which namespaces hold a function whose signature speaks which vocabulary, as a set of
   `[namespace vocabulary]` name pairs. A namespace speaking one language is inside a domain;
   one speaking two is where they meet."
  [db]
  (set (cq/q '[:find ?nn ?vn :in $ %
               :where (speaks ?f ?voc) (child ?ns ?f) (is ?ns :fukan.common.extraction.clojure.module/Ns)
                      [?ns :entity/name ?nn] [?voc :entity/name ?vn]]
             db (s/vocab-rules))))

(defn translators
  "The functions whose signature speaks more than one vocabulary, as a map from `[namespace
   function]` to the set of vocabulary names — the places one domain's language is turned into
   another's."
  [db]
  (->> (cq/q '[:find ?nn ?fn ?vn :in $ %
               :where (speaks ?f ?voc) (child ?ns ?f) (is ?ns :fukan.common.extraction.clojure.module/Ns)
                      [?ns :entity/name ?nn] [?f :entity/name ?fn] [?voc :entity/name ?vn]]
             db (s/vocab-rules))
       (reduce (fn [m [n f v]] (update m [n f] (fnil conj #{}) v)) {})
       (filter #(next (val %)))
       (into {})))

;; ── how much of the vocabulary is spoken ─────────────────────────────────────
;; The other direction from the signature law. That law sees code saying a word the vocabulary
;; lacks; these see the vocabulary holding words nothing says. Each is computed POSITIVELY — the
;; attributes something takes, gives or selects, gathered by three queries, and those a spoken
;; attribute embeds, followed here over the `:embeds` facts — and what is not spoken is the set
;; difference, taken here. Asked as a negation (an attribute with no
;; `takes-attribute`), the engine would evaluate the whole of `speaks-of`, recursion through
;; `schema-part+` included, for every attribute the model holds.

(def ^:private ns-sort :fukan.common.extraction.clojure.module/Ns)

(defn vocabularies
  "Each vocabulary as declared: `{name {:shapes {shape :entity|:value} :draws-on #{name}}}`."
  [db]
  (let [rules  (s/vocab-rules)
        shapes (fn [tag]
                 (cq/q (list :find '?vn '?sn :in '$ '%
                             :where '(declares-shape ?v ?s) (list 'is '?s tag)
                             '[?v :entity/name ?vn] '[?s :entity/name ?sn])
                       db rules))
        named  (cq/q '[:find [?n ...] :in $ % :where (is ?v ::Vocabulary) [?v :entity/name ?n]]
                     db rules)
        uses   (cq/q '[:find ?an ?bn :in $ %
                       :where (draws-on ?a ?b) [?a :entity/name ?an] [?b :entity/name ?bn]]
                     db rules)
        empty  (into {} (map (fn [n] [n {:shapes {} :draws-on #{}}])) named)]
    (as-> empty m
      (reduce (fn [m [v s]] (assoc-in m [v :shapes s] :entity)) m (shapes ::Entity))
      (reduce (fn [m [v s]] (assoc-in m [v :shapes s] :value)) m (shapes ::Value))
      (reduce (fn [m [a b]] (update-in m [a :draws-on] conj b)) m uses))))

(defn coverage
  "How much of each vocabulary is spoken, and by what: `{vocabulary {:spoken n :through n :total n
   :shapes {shape {:sort :entity|:value :spoken n :through n :total n :attributes {attribute
   row}}}}}`, each row `{:kind \"stored\"|\"ref\"|\"many\"|\"derived\" :refers-to entity? :takes n
   :gives n :views n :namespaces #{ns} :spoken? bool :through #{attribute}?}`; `:spoken` counts
   every attribute spoken, `:through` those of them spoken through embedding.

   An attribute is SPOKEN when a signature — an authored Operation's or a function's — takes or
   gives it, or a declared view selects it; `:takes`/`:gives` count the things whose signature
   does, `:views` the views selecting it, `:namespaces` the namespaces holding a function that
   takes or gives it. It is also spoken THROUGH EMBEDDING: a value shape passes whole under the
   attribute embedding it, so every attribute of a shape a spoken attribute embeds is spoken —
   transitively, a shape nested in a shape included. Such a row carries `:through`, the set of
   embedding attributes it is spoken through (each the one directly embedding its shape), and its
   own counts stay what is said of it directly.

   A reading, not a law: a vocabulary may declare a word before any code says it, and how much
   of it is said yet is what this measures."
  [db]
  (let [rules    (s/vocab-rules)
        pairs    (fn [rel] (cq/q (list :find '?an '?x :in '$ '%
                                       :where (list rel '?x '?a) '[?a :entity/name ?an])
                                 db rules))
        takes    (pairs 'takes-attribute)
        gives    (pairs 'gives-attribute)
        selected (cq/q '[:find ?an ?v :in $ % :where (selects ?v ?a) [?a :entity/name ?an]] db rules)
        home     (into {} (cq/q (list :find '?x '?nn :in '$ '%
                                      :where '(child ?ns ?x) (list 'is '?ns ns-sort) '[?ns :entity/name ?nn])
                                db rules))
        count-by (fn [rows] (update-vals (group-by first rows) #(count (set (map second %)))))
        n-takes  (count-by takes)
        n-gives  (count-by gives)
        n-views  (count-by selected)
        nss      (reduce (fn [m [a x]] (if-let [n (home x)] (update m a (fnil conj #{}) n) m))
                         {} (concat takes gives))
        rows     (cq/q '[:find ?vn ?sn ?an ?k :in $ %
                         :where (declares-shape ?v ?s) (attribute ?s ?a)
                                [?v :entity/name ?vn] [?s :entity/name ?sn]
                                [?a :entity/name ?an] [?a :val/kind ?k]]
                       db rules)
        embeds   (reduce (fn [m [a s]] (update m a (fnil conj #{}) s)) {}
                         (cq/q '[:find ?an ?sn :in $ %
                                 :where (embeds ?a ?s) [?a :entity/name ?an] [?s :entity/name ?sn]]
                               db rules))
        members  (reduce (fn [m [_ s a _]] (update m s (fnil conj #{}) a)) {} rows)
        direct   (set (map first (concat takes gives selected)))
        ;; attribute -> the embedding attributes it is spoken through, followed from every
        ;; directly spoken attribute to a fixpoint
        through  (loop [front direct, seen direct, acc {}]
                   (if (empty? front)
                     acc
                     (let [step (for [a front, s (embeds a), b (members s)] [b a])
                           acc  (reduce (fn [m [b a]] (update m b (fnil conj #{}) a)) acc step)
                           new  (remove seen (map first step))]
                       (recur (set new) (into seen new) acc))))
        targets  (into {} (cq/q '[:find ?an ?fn :in $ %
                                  :where (refers-to ?a ?f) [?a :entity/name ?an] [?f :entity/name ?fn]]
                                db rules))
        sorts    (into {} (for [[v {:keys [shapes]}] (vocabularies db), [s t] shapes] [[v s] t]))
        row      (fn [a k]
                   (let [t (n-takes a 0) g (n-gives a 0) v (n-views a 0)]
                     (cond-> {:kind k :takes t :gives g :views v
                              :namespaces (nss a #{}) :spoken? (or (pos? (+ t g v)) (contains? through a))}
                       (through a) (assoc :through (through a))
                       (targets a) (assoc :refers-to (targets a)))))
        tally    (fn [m] (assoc m :spoken (count (filter :spoken? (vals (:attributes m))))
                                  :through (count (filter :through (vals (:attributes m))))
                                  :total (count (:attributes m))))
        shaped   (reduce (fn [m [v s a k]]
                           (assoc-in m [v :shapes s :attributes a] (row a k)))
                         {} rows)]
    (into {}
          (for [[v voc] shaped
                :let [shapes (into {} (for [[s m] (:shapes voc)]
                                        [s (tally (assoc m :sort (sorts [v s])))]))]]
            [v {:shapes  shapes
                :spoken  (reduce + (map :spoken (vals shapes)))
                :through (reduce + (map :through (vals shapes)))
                :total   (reduce + (map :total (vals shapes)))}]))))

(defn unspoken
  "The attributes of every vocabulary that no signature takes or gives, no view selects and no
   spoken attribute embeds, as a set of `[vocabulary shape attribute]` name triples —
   `coverage`'s gaps."
  ([db] (unspoken db (coverage db)))
  ([_db cov]
   (set (for [[v {:keys [shapes]}] cov, [s {:keys [attributes]}] shapes,
              [a {:keys [spoken?]}] attributes :when (not spoken?)]
          [v s a]))))
