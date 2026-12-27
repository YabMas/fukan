(ns fukan.canvas.core.declared
  "A `defstructure` as the Lexicon shape it declares and a `defrelation` as the Lexicon query, and each
   read as the kernel's definition of it.

   The shape or the query is the declaration: plain data holding everything the form said. The
   registry (`fukan.canvas.core.structure`) keeps those, and the definition the kernel works with is
   only ever READ from one here. A function a declaration needs, its reader or
   its authoring syntax, is NAMED in the shape and found when it is called, so a declaration can say
   what evaluates it without requiring it.

   A sort `:a.b/Name` is the shape `:a.b.Name`, and its slot `:calls` the attribute
   `:a.b.Name/calls`: the name a law's clause already means by it (`fukan.canvas.core.attribute`)."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [lexicon.core :as lexicon]))

;; ── which Lexicon ─────────────────────────────────────────────────────────────
;; A consumer's own pin of Lexicon wins over the one this repository holds, so an older one can be
;; what is on the classpath. Said here, before the first form that needs what it lacks.

(defn- coordinate
  "The Lexicon to put beside this fukan, as a deps.edn entry: the one in its own tree."
  []
  (let [here (some-> (io/resource "fukan/canvas/core/declared.clj") str)
        root (second (re-matches #"file:(.*)/src/fukan/canvas/core/declared\.clj" (or here "")))]
    (str "io.github.YabMas/lexicon {:local/root " (pr-str (str (or root "<fukan>") "/lexicon")) "}")))

(let [missing (remove #(ns-resolve 'lexicon.core %) '[describe-shape query])]
  (when (seq missing)
    (throw (ex-info (str "The Lexicon on the classpath (" (io/resource "lexicon/core.clj") ") is older "
                         "than this fukan needs: it has no " (str/join ", " missing) ". A project's own "
                         "pin of Lexicon wins over fukan's. Where the project or alias names fukan/fukan, "
                         "add beside it:  " (coordinate) "  A pin of Lexicon under another library name "
                         "has to take this one, or two of them stand on the classpath.")
                    {:missing (vec missing) :add (coordinate)}))))

;; ── names ─────────────────────────────────────────────────────────────────────

(defn ^{:malli/schema [:=> [:cat :keyword] :keyword]}
  shape-name
  "The shape a sort's tag names, or `:lexicon/any` for the wildcard. A sort's own name has no dot:
   the shape's is read back by its last one."
  [tag]
  (cond (= :Any tag) :lexicon/any
        (or (nil? (namespace tag)) (str/includes? (name tag) "."))
        (throw (ex-info (str "sort " tag " cannot be declared: a sort's tag is its namespace and a name "
                             "with no dot in it")
                        {:tag tag}))
        :else (keyword (str (namespace tag) "." (name tag)))))

(defn- sort-tag [shape]
  (if (= :lexicon/any shape)
    :Any
    (let [s (subs (str shape) 1), i (str/last-index-of s ".")]
      (when-not i
        (throw (ex-info (str "shape " shape " is no sort: a sort's shape is named <namespace>.<Name>")
                        {:shape shape})))
      (keyword (subs s 0 i) (subs s (inc i))))))

;; ── slots ─────────────────────────────────────────────────────────────────────

(def ^:private plural
  "The schema of a slot holding several, by its cardinality. What it holds are nodes, so ids."
  {:many [:sequential :string]
   :some [:sequential {:min 1} :string]
   :set  [:set :string]})

(def ^:private cardinality (into {} (map (fn [[k v]] [v k])) plural))

(defn ^{:malli/schema [:=> [:catn [:tag :keyword] [:rel :keyword] [:card :keyword] [:target :any] [:options :any]] :any]}
  slot
  "The attribute sort `tag` declares by its slot `rel`: `target` a type form, or `{:sorts [tag …]}`,
   the sorts it holds instances of; `options` the slot's own, carried."
  [tag rel card target options]
  (let [sorts (when (map? target) (mapv shape-name (:sorts target)))]
    [(keyword (subs (str (shape-name tag)) 1) (name rel))
     (cond-> (or options {})
       (= :optional card) (assoc :optional true)
       sorts              (assoc :lexicon/ref (if (next sorts) sorts (first sorts))))
     (cond (nil? sorts)            target
           (contains? plural card) (plural card)
           :else                   :string)]))

(defn- attribute->slot [{:keys [key kind to optional? schema properties]}]
  (let [rel (keyword (name key))]
    (merge
     (if (= :stored kind)
       {:rel rel :card (if optional? :optional :one) :target schema :type-form? true}
       (cond-> {:rel    rel
                :card   (cond (= :refs kind) (cardinality schema)
                              optional?      :optional
                              :else          :one)
                :target (sort-tag (if (vector? to) (first to) to))
                :type-form? false}
         (vector? to) (assoc :alts (mapv sort-tag to))))
     properties)))

;; ── laws ──────────────────────────────────────────────────────────────────────

(defn- invariant->law [tag {:keys [name doc violation] :as invariant}]
  (merge {:key name :desc doc :where violation :owner tag}
         (dissoc invariant :name :doc :violation)))

;; ── the whole ─────────────────────────────────────────────────────────────────

(defn ^{:malli/schema [:=> [:catn [:tag :keyword] [:said :any] [:slots :any]] :any]}
  shape
  "The shape sort `tag` declares: what it says of itself, less what it leaves unsaid, and its slots'
   attributes."
  [tag said slots]
  (into [:map (into {:lexicon/name (shape-name tag)} (filter (comp some? val)) said)] slots))

(defn- named
  "The function `sym` names, looked up at every call: a reload replaces it."
  [sym]
  (fn [& args]
    (apply (or (requiring-resolve sym)
               (throw (ex-info (str "no function " sym ", which a declaration names") {:symbol sym})))
           args)))

(defn- read-shape
  "The structure definition `shape` declares, with the slots it declares ITSELF; what it has from
   its genus is the registry's to add."
  [shape]
  (let [{:keys [name value? sub doc invariants properties attributes]} (lexicon/describe-shape shape)
        {:fukan/keys [statement eq reader syntax passes]} properties
        tag   (sort-tag name)
        slots (mapv attribute->slot attributes)]
    (cond-> {:tag tag :doc doc :slots slots :value? (boolean value?) :eq eq
             :laws (mapv #(invariant->law tag %) invariants)}
      statement (assoc :statement? true)
      sub       (assoc :sub (sort-tag sub) :authored-slots slots)
      reader    (assoc :reader (named reader))
      syntax    (assoc :syntax (named syntax))
      passes    (assoc :passes passes))))

;; ── relations ─────────────────────────────────────────────────────────────────
;; A relation is a query that belongs to no sort. Two things one may say are fukan's own, carried in
;; its own keys: which positions of its head AGGREGATE (`:fukan/aggregates`, position → function), and
;; the EXPRESSION over other relations it is defined from (`:fukan/inclusion`), when it is not simply
;; `:sub` of one.

(defn ^{:malli/schema [:=> [:catn [:tag :keyword] [:doc :any] [:ns :string] [:incl :any] [:rule :any]] :any]}
  relation
  "The query relation `tag` declares, in namespace `ns`: its inclusion `{:incl :expr}` and its rule
   `{:head :bodies}`, each nil when it has none."
  [tag doc ns {:keys [incl expr] :as inclusion} {:keys [head bodies] :as rule}]
  (let [aggregates (into {} (keep-indexed (fn [i a] (when (seq? a) [i (first a)]))) head)]
    (cond-> {:name (symbol (name tag)) :doc doc :fukan/ns ns}
      (= :sub incl)                         (assoc :sub (symbol (name expr)))
      (and inclusion (not= :sub incl))      (assoc :fukan/inclusion inclusion)
      rule                                  (assoc :params (mapv #(if (seq? %) (second %) %) head))
      (and rule (= 1 (count bodies)))       (assoc :where (first bodies))
      (and rule (not= 1 (count bodies)))    (assoc :cases (mapv (fn [b] {:where b}) bodies))
      (seq aggregates)                      (assoc :fukan/aggregates aggregates))))

(defn- read-query [q]
  (let [{:keys [name doc params where cases sub]} (lexicon/query q)
        {:fukan/keys [ns inclusion aggregates]} q
        inclusion (if sub {:incl :sub :expr (keyword sub)} inclusion)]
    (cond-> {:tag (keyword name) :doc doc :ns ns :slots [] :laws [] :relation-element true}
      inclusion (assoc :relation-incl inclusion)
      params    (assoc :derived-rule
                       {:head   (vec (map-indexed (fn [i v] (if-let [f (get aggregates i)] (list f v) v)) params))
                        :bodies (if where [where] (mapv :where cases))}))))

(defn ^{:malli/schema [:=> [:cat :any] :any]}
  read-declaration
  "The kernel's definition of what `declaration` declares: a sort by its shape, a relation by its
   query."
  [declaration]
  (if (map? declaration) (read-query declaration) (read-shape declaration)))
