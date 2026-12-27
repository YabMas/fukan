(ns fukan.cozo.mirror
  "The Cozo substrate WRITE layer — `[e a v]` triples → typed EAV stored relations. Datoms are
   partitioned by VALUE TYPE into three set-relations, each keyed on the whole `(e, a, v)` triple
   (a datom is unique by its triple):
     t_int  {e: Int, a: String, v: Int}
     t_str  {e: Int, a: String, v: String}   ; strings, stringified keywords,
                                              ; and pr-str'd compound/other values
     t_bool {e: Int, a: String, v: Bool}
   The attribute keyword is stored as a plain string with no leading colon
   (`:rel/from` → \"rel/from\"), matching how the CozoScript reads it. (Named `mirror` from when
   it reflected a datascript db; now simply the substrate's only write path.)

   Each relation also carries a secondary `(a, v)` index, and the primary key is why: keying on
   the whole triple orders a relation by `e`, so the one access pattern the query compiler emits
   most — bind an attribute and a value, leave the entity free — is the one the key cannot serve.
   See `load-datoms`. One derived relation stands beside them, for the pattern no index of theirs
   serves: `arrivals`."
  (:require [fukan.canvas.core.attribute :as attribute]
            [fukan.cozo.db :as db]))

(defn- attr->str
  "A datom attribute keyword as a plain string, no leading colon: :rel/from →
   \"rel/from\". (`namespace`/`name` to keep the slash.)"
  [a]
  (subs (str a) 1))

(defn- classify
  "Bucket a datom value for the typed EAV mirror: returns `[bucket coerced-v]`
   where bucket is `:int`/`:str`/`:bool`. Keywords are stringified (no colon) and
   any other compound value is `pr-str`'d — both land in the `:str` bucket (the
   catch-all), so the mirror never drops a datom."
  [v]
  (cond
    (boolean? v) [:bool v]
    (integer? v) [:int v]
    (string? v)  [:str v]
    (keyword? v) [:str (subs (str v) 1)]
    :else        [:str (pr-str v)]))

(defn- triple->row
  "An `[e a v]` triple (a = attribute keyword) as the `[bucket [e a-str v]]` it
   loads to. The one step every datom takes on its way in, so a slot's short name is refused here."
  [[e a v]]
  (let [[bucket cv] (classify v)]
    [bucket [e (attr->str (attribute/stored-attr a)) cv]]))

(def relations
  "The three typed EAV relations, by bucket: stored name + Cozo value type."
  {:int  {:name "t_int"  :type "Int"}
   :str  {:name "t_str"  :type "String"}
   :bool {:name "t_bool" :type "Bool"}})

(def arrivals
  "What arrives at a node, by kind: one row per relation, keyed on its target, then its kind. The
   EAV relations hold a relation as three datoms, and no index of theirs spans two, so a hop taken
   backwards read everything arriving at the target to keep the kind it wanted. Derived from them
   and written with them, so it never says more or less than they do."
  {:name "r_to" :columns "{to: Int, kind: String, r: Int}"})

(def ^:private put-batch
  "How many rows one `:put` carries. The rows of one query cross to Cozo as one JSON string,
   and the native memory spent taking it in stays resident after, so a whole bucket in one string
   sets the process's peak."
  20000)

(defn- put-rows!
  "Put `rows` (`[e a v]`) into the stored relation `name`, `put-batch` at a time; none, no query."
  [cdb name rows]
  (doseq [batch (partition-all put-batch rows)]
    (db/q cdb (str "?[e, a, v] <- $rows :put " name " {e, a, v}") {:rows (vec batch)})))

(defn- put-arrivals!
  "Add to `arrivals` the relations whose datoms are in `buckets`. A relation's datoms are written
   together, so a batch says all it needs to; one that carries half of a relation is answered from
   what is stored, the other half being there or not yet."
  [cdb buckets]
  (let [valued  (fn [bucket attr] (into {} (for [[e a v] (get buckets bucket) :when (= a attr)] [e v])))
        targets (valued :int "rel/to")
        kinds   (valued :str "rel/kind")
        put     (str ":put " (:name arrivals) " {to, kind, r}")]
    (if (= (set (keys targets)) (set (keys kinds)))
      (doseq [batch (partition-all put-batch (for [[r to] targets] [to (kinds r) r]))]
        (db/q cdb (str "?[to, kind, r] <- $rows " put) {:rows (vec batch)}))
      (db/q cdb (str "?[to, kind, r] := *t_int[r, 'rel/to', to], *t_str[r, 'rel/kind', kind] " put)))))

(defn- datoms->buckets
  "Group `[e a v]` triples into `{:int #{[e a v]…} :str #{…} :bool #{…}}` by value
   type — the engine-neutral partition both build paths share."
  [triples]
  (reduce (fn [acc t]
            (let [[bucket row] (triple->row t)]
              (update acc bucket conj row)))
          {:int #{} :str #{} :bool #{}}
          triples))

(defn ^{:malli/schema [:=> [:cat :any] :CozoDb]}
  load-datoms
  "Open a fresh Cozo db and load the `[e a v]` triples into the typed EAV relations;
   returns the open db (caller closes). The substrate WRITE the native build assembles into."
  [triples]
  (let [buckets (datoms->buckets triples)
        cdb     (db/open)]
    (doseq [[bucket {:keys [name type]}] relations]
      (db/q cdb (str ":create " name " {e: Int, a: String, v: " type "}"))
      (put-rows! cdb name (get buckets bucket))
      ;; The secondary `(a, v)` index. A clause that binds an attribute and a value and leaves
      ;; the entity free — every sort pin, every relation hop — has no key prefix to seek and
      ;; scans the whole bucket without it; roughly half of `check` on this project's model is
      ;; that scanning, and a genus's kind rule pays it once per species. Built after the load
      ;; so the bulk `:put` is not maintaining it row by row, and built for a bucket that loads
      ;; empty too, because `insert-datoms` may fill it later.
      (db/q cdb (str "::index create " name ":av {a, v}")))
    (db/q cdb (str ":create " (:name arrivals) " " (:columns arrivals)))
    (put-arrivals! cdb buckets)
    cdb))

(defn ^{:malli/schema [:=> [:cat :CozoDb :any] :CozoDb]}
  insert-datoms
  "INSERT `[e a v]` triples into an ALREADY-OPEN Cozo db (`:put`, not `:create`) — the additive
   analog of `load-datoms`, for grounding extra datoms (the native grammar reflection) onto an
   existing substrate. Returns `cdb`."
  [cdb triples]
  (let [buckets (datoms->buckets triples)]
    (doseq [[bucket {:keys [name]}] relations]
      (put-rows! cdb name (get buckets bucket)))
    (put-arrivals! cdb buckets)
    ;; the handle is the same handle, so whatever is kept over its contents must be told
    (db/wrote! cdb))
  cdb)
