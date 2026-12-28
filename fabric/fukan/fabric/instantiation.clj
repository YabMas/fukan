(ns fukan.fabric.instantiation
  "Fabric — the INSTANTIATION PASS: evaluates a generic's selection and makes one Claim per element it
   chooses. `Generic` (`fukan.fabric.generic`) names it, and says what an instance is."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [fukan.cozo.query :as cq]
            [fukan.fabric.claim]
            [fukan.fabric.facts :as facts]
            [fukan.fabric.generic]
            [fukan.fabric.selection :as selection]))

(def plane
  "The plane the instantiation pass puts every instance on."
  "instances")

(def ^:private forbidden-sorts
  #{:fukan.fabric.claim/Claim :fukan.fabric.generic/Generic})

(defn- refuse-selection!
  "Throw unless `form`, the selection of the generic `gid`, reads the design alone: it names no
   relation of the fabric's own (`fabric-…`), no claim or generic sort, and not `instance-of`."
  [gid form]
  (doseq [x (tree-seq coll? seq form)
          :let [bad (cond
                      (and (symbol? x) (str/starts-with? (name x) "fabric-")) x
                      (and (symbol? x) (#{"instance-of" "Claim" "Generic"} (name x))) x
                      (and (keyword? x) (forbidden-sorts x)) x)]
          :when bad]
    (throw (ex-info (str "the generic " gid " selects through " (pr-str bad)
                         " — a selection reads the design, never claims or what the fabric derives")
                    {:generic gid :clause bad}))))

(defn- selections
  "`{generic-id #{element-id}}` — what each generic's selection chooses in `db`, refusing one that
   reads through the fabric (`refuse-selection!`)."
  [db]
  (into {}
        (for [[gid sel] (cq/q '[:find ?gid ?sel :in $ % :where
                                (is ?g :fukan.fabric.generic/Generic)
                                [?g :entity/id ?gid] [?g :val/select ?sel]]
                              db [])
              :let [form (cond-> sel (string? sel) edn/read-string)]]
          (do (refuse-selection! gid form)
              [gid (selection/chosen db form)]))))

(defn ^{:malli/schema [:=> [:cat :any :any] :nil]}
  verify-selections
  "Refuse, naming the generic, a selection the WHOLE model `full` answers otherwise than the design
   `design` it was evaluated over: one that reads what a producer made — the code, the domain, the
   ledger — rather than the design. Such a selection would otherwise choose silently from the
   design alone, often nothing at all, and its generic would read as holding of every element it
   chose, which is no element."
  [design full]
  (let [d (selections design)
        f (selections full)]
    (doseq [[gid chosen] (sort-by key f)
            :let [alone (get d gid #{})]
            :when (not= chosen alone)]
      (throw (ex-info (str "the generic " gid " chooses " (count chosen) " element(s) from the whole model but "
                           (count alone) " from the design alone — its selection reads what a producer made"
                           " (code, the domain, the ledger), not the design"
                           (let [extra (sort (remove alone chosen))]
                             (when (seq extra) (str "; only the whole model offers " (pr-str (vec (take 5 extra)))))))
                      {:generic gid :whole (count chosen) :design (count alone)})))
    nil))

(defn ^{:malli/schema [:=> [:cat :any] [:vector :map]]}
  instance-nodes
  "Every instance the generics of the DESIGN db `db` select, as facts nodes: for each generic and
   each element its `:select` binds to `?n`, a Claim `<generic>@<element>` — the generic's text,
   kind and source, owned by the element and reading it alone. A generic whose selection reads
   beyond the design is refused (`refuse-selection!`); one with no selection selects nothing
   (a law names it)."
  [db]
  (vec
   (for [[g gid sel kind source] (sort-by second
                                          (cq/q '[:find ?g ?gid ?sel ?k ?s :in $ % :where
                                                  (is ?g :fukan.fabric.generic/Generic)
                                                  [?g :entity/id ?gid] [?g :val/select ?sel]
                                                  [?g :val/kind ?k] [?g :val/source ?s]]
                                                db []))
         :let [form (cond-> sel (string? sel) edn/read-string)
               doc  (or (:entity/doc (cq/entity db g)) "")
               _    (refuse-selection! gid form)]
         tid  (selection/chosen db form)]
     {:sort  :fukan.fabric.claim/Claim
      :id    (str gid "@" tid)
      :doc   doc
      :slots {:owner tid :reads [tid] :instance-of gid :kind kind :source source}})))

(defn ^{:malli/schema [:=> [:cat :any] [:map-of :string [:vector :any]]]}
  instances
  "The instantiation pass over the DESIGN db `db`: `{plane roots}`, every instance its generics
   select, checked as facts are (`facts/nodes->roots`)."
  [db]
  (let [known (set (map first (cq/q '[:find ?i :in $ :where [?n :entity/id ?i]] db)))]
    {plane (facts/nodes->roots "the instantiation pass" (instance-nodes db) known)}))

(def pass
  "The instantiation pass, as a build runs it (`fukan.model.pipeline`)."
  {:produce instances :verify verify-selections})
