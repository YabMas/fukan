(ns fukan.fabric.generic
  "Fabric — `Generic`: one claim stated once for every element in a role — `Claim<T>`. Its TEXT is
   its docstring, as a claim's is; `:select` chooses the elements it is stated of, a datalog
   selection binding `?n` over the design, read the way a law's `:where` is. What holds of each
   chosen element is an INSTANCE: an ordinary `Claim` with `:instance-of` the generic, owned by the
   element it is about and reading that element alone (`fukan.fabric.claim`).

   A generic is not itself a claim. It is never live, due or moot: nothing is asked of it but its
   form, which every instance shares (`fukan.fabric.calculus`). Its instances are wanted while the
   element HOLDING it (`:owner`, the generic's holder) is wanted, whatever else wants their own
   elements.

   - `:owner` — the element that holds the generic: whose design act stated it, and every
     instance's why. Not the instances' owner.
   - `:kind`, `:source` — what each instance is: a guarantee or an assumption, judged or computed.
   - `:select` — the selection, binding `?n`. It quantifies over the design: a role an element
     plays, a quality a rule derives, a sort — never one of them to the exclusion of the others,
     since an element may be chosen by any number of generics and by one through several roles. It
     reads the CODE only through a role whose description found the players (`fukan.fabric.role`):
     a found player is chosen by its identity, which is the one the instance is about.

   INSTANCES ARE PRODUCED, never authored. Fukan's datalog mints no node, so a selection cannot
   derive one; the instantiation pass (`instances`, registered as a design producer with the
   kernel's build) assembles the DESIGN alone — the declaration and its facts, and the players the
   role pass found; no code, no ledger, no instance — evaluates every generic's selection over it, and adds one instance per generic
   and element it chooses, on the plane `plane`. Two consequences are the point:

   - a selection reads the design and nothing derived from it: it is evaluated before any
     instance, verdict or code exists; one naming a fabric relation or the claim sorts is refused by
     name, and one the whole model answers otherwise — it reads code, or anything else a producer
     made — is refused once the model is built (`verify-selections`), never left to choose from the
     design alone, which would choose nothing and read as satisfied. So it is a ROLE, stable under the change that makes an instance hold — never a count
     of remaining work, which would unbind each element as it was fixed.
   - an instance's text IS its generic's, and its identity is `<generic>@<element>`: rewording
     the generic moves every instance's digest, so every verdict on one goes stale; a law refuses
     an instance from anywhere else (`fukan.fabric.claim`)."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [fukan.canvas.core.lens :as lens]
            [fukan.canvas.core.structure :refer [defstructure defrelation]]
            [fukan.canvas.core.substrate :as sub]
            [fukan.cozo.query :as cq]
            [fukan.model.extraction :as extraction]
            [fukan.fabric.level]
            [fukan.fabric.produced :as produced]
            [fukan.fabric.facts :as facts]))

(defstructure ^:statement Generic
  "One statement for every element its selection chooses: the docstring is the statement,
   `:owner` the element holding it, `:kind` and `:source` what its instances are, `:select` the
   selection binding `?n`."
  {:owner  [{:enclosing :fill} Any]
   :kind   [:enum "guarantee" "assumption"]
   :source [:enum "computed" "judged"]
   :select [:? {:form true} :any]}

  (law "a generic chooses its elements by a selection"
    {:key :fabric/generic-unselected
     :offenders [?g]
     :where [(is ?g ::Generic) (not-join [?g] [?g :val/select ?s])]})

  (law "a generic's holder is at some level — an element in no level holds no generic"
    {:key :fabric/generic-holder-in-no-level
     :offenders [?g ?p]
     :where [(fabric-generic-holder ?g ?p) (not-join [?p] (fabric-level-of ?p ?l))]}))

(defrelation :fabric-generic-holder
  "The element `?p` holding the generic `?g`."
  [?g ?p]
  [(is ?g ::Generic) (owner ?g ?x) (fabric-resolves ?x ?p)])

;; ── the instantiation pass ───────────────────────────────────────────────────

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
        (for [[gid sel] (cq/q '[:find ?gid ?sel :in $ :where
                                [?g :structure/of :fukan.fabric.generic/Generic]
                                [?g :entity/id ?gid] [?g :val/select ?sel]]
                              db)
              :let [form (cond-> sel (string? sel) edn/read-string)]]
          (do (refuse-selection! gid form)
              [gid (set (keep #(produced/id-of db %) (lens/focus-nodes db form)))]))))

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
                                          (cq/q '[:find ?g ?gid ?sel ?k ?s :in $ :where
                                                  [?g :structure/of :fukan.fabric.generic/Generic]
                                                  [?g :entity/id ?gid] [?g :val/select ?sel]
                                                  [?g :val/kind ?k] [?g :val/source ?s]]
                                                db))
         :let [form (cond-> sel (string? sel) edn/read-string)
               doc  (or (:entity/doc (cq/entity db g)) "")
               _    (refuse-selection! gid form)]
         tid  (sort (distinct (keep #(produced/id-of db %) (lens/focus-nodes db form))))]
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

(defn- declares-generic?
  "Whether the namespaces `ns-syms` or the facts `planes` declare a generic — what decides whether a
   build pays for the pass."
  [ns-syms planes]
  (boolean
   (or (some (fn [n] (some (fn [[_ v]] (let [iv (when (bound? v) @v)]
                                         (and (sub/instance-value? iv) (= ::Generic (:tag iv)))))
                           (ns-interns n)))
             ns-syms)
       (some (fn [[_ roots]] (some (fn [[_ iv]] (= ::Generic (:tag iv))) roots)) planes))))

(extraction/register-design-producer! ::instances {:wants? declares-generic? :produce instances
                                                  :verify verify-selections})
