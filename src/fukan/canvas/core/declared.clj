(ns fukan.canvas.core.declared
  "A `defstructure` as the Lexicon shape it declares, and that shape read as the kernel's structure
   definition.

   The shape is the declaration: plain data, a Malli map with `:lexicon/*` words, holding everything
   the form said. The registry (`fukan.canvas.core.structure`) keeps shapes, and the definition the
   kernel works with is only ever READ from one here. A function a declaration needs, its reader or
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

(let [missing (remove #(ns-resolve 'lexicon.core %) '[describe-shape])]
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

(defn- slot->entry [owner {:keys [rel card target type-form? alts] :as slot}]
  [(keyword (subs (str owner) 1) (name rel))
   (cond-> (dissoc slot :rel :card :target :type-form? :alts)
     (= :optional card) (assoc :optional true)
     (not type-form?)   (assoc :lexicon/ref (if alts (mapv shape-name alts) (shape-name target))))
   (cond type-form?              target
         (contains? plural card) (plural card)
         :else                   :string)])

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

(defn- law->invariant [{:keys [key desc where] :as law}]
  (merge {:name key :doc desc :violation where}
         (into {} (filter (comp some? val)) (dissoc law :key :desc :where :owner))))

(defn- invariant->law [tag {:keys [name doc violation] :as invariant}]
  (merge {:key name :desc doc :where violation :owner tag}
         (dissoc invariant :name :doc :violation)))

;; ── the whole ─────────────────────────────────────────────────────────────────

(defn- named
  "The function `sym` names, looked up at every call: a reload replaces it."
  [sym]
  (fn [& args]
    (apply (or (requiring-resolve sym)
               (throw (ex-info (str "no function " sym ", which a declaration names") {:symbol sym})))
           args)))

(defn ^{:malli/schema [:=> [:cat :any] :any]}
  sdef->shape
  "The Lexicon shape structure definition `sdef` declares: its own slots, its genus by name."
  [{:keys [tag doc value? sub slots authored-slots laws eq reader syntax statement?]}]
  (let [n (shape-name tag)]
    (into [:map (cond-> {:lexicon/name n}
                  doc        (assoc :lexicon/doc doc)
                  value?     (assoc :lexicon/value true)
                  sub        (assoc :lexicon/sub (shape-name sub))
                  (seq laws) (assoc :lexicon/invariants (mapv law->invariant laws))
                  statement? (assoc :fukan/statement true)
                  eq         (assoc :fukan/eq eq)
                  reader     (assoc :fukan/reader reader)
                  syntax     (assoc :fukan/syntax syntax))]
          (map #(slot->entry n %))
          (or authored-slots slots))))

(defn ^{:malli/schema [:=> [:cat :any] :any]}
  read-shape
  "The structure definition `shape` declares, with the slots it declares ITSELF; what it has from
   its genus is the registry's to add."
  [shape]
  (let [{:keys [name value? sub doc invariants properties attributes]} (lexicon/describe-shape shape)
        {:fukan/keys [statement eq reader syntax]} properties
        tag   (sort-tag name)
        slots (mapv attribute->slot attributes)]
    (cond-> {:tag tag :doc doc :slots slots :value? (boolean value?) :eq eq
             :laws (mapv #(invariant->law tag %) invariants)}
      statement (assoc :statement? true)
      sub       (assoc :sub (sort-tag sub) :authored-slots slots)
      reader    (assoc :reader (named reader))
      syntax    (assoc :syntax (named syntax)))))
