(ns fukan.fabric.model
  "The model the fabric's readings are taken over, and what a rename does to its digests: the
   declaration, the code, the ledger and the facts, put into one build.

   Apart from the readings (`fukan.fabric.liveness`), which are handed a model and read no file and
   no code: what the world holds is gathered here, and what follows from it is decided there."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [fukan.canvas.core.assemble :as assemble]
            [fukan.canvas.core.substrate :as sub]
            [fukan.canvas.ingestion.canvas-source :as canvas-source]
            [fukan.cozo.db :as db]
            [fukan.cozo.query :as cq]
            [fukan.model.extraction :as extraction]
            [fukan.model.pipeline :as pipeline]
            ;; the whole tier, so every sort a facts file may name is declared before it is read
            [fukan.fabric]
            [fukan.fabric.instantiation :as instantiation]
            [fukan.fabric.players :as players]
            [fukan.fabric.facts :as fabric-facts]
            [fukan.fabric.ledger :as ledger]))

(def ^:private trim-from
  "How many trace entries a ledger holds before `build` pays for a model without it, to leave its
   stale evidence out (`ledger/trimmed`). Below it the ledger costs less to load than that model
   does to build."
  50000)

(defn- node-digests
  "`{identity #{digest}}` of every node of `db`, or of those named in `ids`: the digests a record
   tracing the node may name and be current — its own, its digest with its docstring where it has
   one apart, and its digest before its source digest took in more (`fabric-digest-current`)."
  ([db] (reduce (fn [m [i d]] (update m i (fnil conj #{}) d)) {}
                (concat (cq/q '[:find ?i ?d :in $ :where [?n :entity/id ?i] [?n :digest/self ?d]] db)
                        (cq/q '[:find ?i ?d :in $ :where [?n :entity/id ?i] [?n :digest/with-doc ?d]] db)
                        (cq/q '[:find ?i ?d :in $ :where [?n :entity/id ?i] [?n :digest/before ?d]] db))))
  ([db ids] (select-keys (node-digests db) ids)))

(defn- with-ledger
  "The model `(model ledger-roots)` builds, over `records` with its stale evidence left out
   (`ledger/trimmed`) when the ledger is large enough to pay for it. What showed a record stale
   is read off a model built without the ledger; once the model with it is built, each node it
   relied on is read again there, and should one be current after all the trimmed model is closed
   and the ledger loaded whole. Either way the calculus answers the same."
  [model records]
  (if (< (transduce (map (comp count :trace)) + 0 records) trim-from)
    (model (ledger/ledger-roots records))
    (let [current (let [db (model [])] (try (node-digests db) (finally (db/close db))))
          {kept :records relied :relied} (ledger/trimmed records current)
          db      (model (ledger/ledger-roots kept))
          now     (try (node-digests db (map first relied))
                       (catch Throwable t (db/close db) (throw t)))]
      (if (some (fn [[i d]] (contains? (get now i) d)) relied)
        (do (db/close db) (model (ledger/ledger-roots records)))
        db))))

(defn ^{:malli/schema [:=> [:cat :map] :any]}
  build
  "The model the verb reads: the instance specs under `spec-dirs`, the code under `src` (a root, or
   several paths comma-separated) through the registered extractor when any of it exists, the ledger `files` on the ledger plane, and
   each facts file of `facts` (`{plane [file …]}`) on the plane it names — and what the design
   producers derive from the declaration and those facts (`pipeline/build-produced`): every
   generic's instances, on the plane the instantiation pass owns. A large ledger's stale evidence is
   left out as it is loaded (`with-ledger`)."
  [{:keys [spec-dirs src ledger] files :facts}]
  (binding [canvas-source/*spec-dirs* spec-dirs]
    (let [nss   (canvas-source/require-canvas-namespaces!)
          ;; `src` a source root, or several paths (comma-separated): a reader that cares only for
          ;; part of a large codebase extracts that part, at a fraction of the whole's cost
          paths (when src (filterv #(.exists (io/file %)) (str/split (str src) #",")))
          code  (cond (empty? paths)     {:roots []}
                      (= 1 (count paths)) (db/timed :extract #(extraction/extract-facts (first paths)))
                      :else              (db/timed :extract #(extraction/extract-facts paths)))
          ;; the ids the model will hold, so a facts node naming one points at it, not at a mention
          known (into (set (for [n nss, [_ v] (ns-interns n)
                                 :let [iv (deref v)]
                                 :when (and (sub/instance-value? iv) (not (:value? iv)))]
                             (sub/var-id v)))
                      (map first (concat (:roots code) (mapcat val (:planes code)))))
          given (fabric-facts/planes files known)
          owned (into #{ledger/plane "code" instantiation/plane players/plane} (keys (:planes code)))
          _     (when-let [p (some owned (keys given))]
                  (throw (ex-info (str "facts cannot be put on the " (pr-str p) " plane — its producer owns it")
                                  {:plane p})))
          facts (update code :planes merge given)
          ;; the facts as the DESIGN alone reads them: a node naming code — an element's
          ;; realization — names something the design build does not hold, so there it is a mention
          ;; that resolves to nothing rather than a relation to a missing node
          declared (set (for [n nss, [_ v] (ns-interns n)
                              :let [iv (deref v)]
                              :when (and (sub/instance-value? iv) (not (:value? iv)))]
                          (sub/var-id v)))
          design (fabric-facts/planes files declared)]
      ;; with what the design producers derive — the players roles' descriptions find, read over
      ;; the design and the code; then the generics' instances, read over the design and those —
      ;; before any verdict is in the model
      (with-ledger #(pipeline/build-produced nss (assoc-in facts [:planes ledger/plane] %) design code)
                   (ledger/read-ledger ledger)))))

;; ── carrying a rename: what a node relating to a moved one was before ────────

(defn ^{:malli/schema [:=> [:cat [:map [:spec-dirs {:optional true} [:vector :string]] [:nss {:optional true} [:sequential :symbol]]]
                            [:map-of :string :string]]
                       [:map-of :string [:map-of :string :string]]]}
  moved-digests
  "`{id {digest-before digest-now}}` for every authored node of the declaration under `spec-dirs`
   that RELATES to a node `renames` (`{old new}`) renamed: its digest now, and the digests it had
   before the rename — the same node with each relation to a renamed node pointing at the old id,
   with and without its docstring (`assemble/node-digest`). A node's digest counts its relations'
   targets by id, so a rename moves it with nothing about it changed; this is what lets a record
   traced at it before be carried (`fukan.fabric.ledger/carried`). Reads the declaration alone — the
   namespaces `nss`, or every canvas namespace under `spec-dirs` — no code, no facts."
  [{:keys [spec-dirs nss]} renames]
  (binding [canvas-source/*spec-dirs* spec-dirs]
    (let [nss    (or nss (canvas-source/require-canvas-namespaces!))
          roots  (for [n nss, [_ v] (ns-interns n)
                       :let [iv (deref v)]
                       :when (and (sub/instance-value? iv) (not (:value? iv)))]
                   [(sub/var-id v) (cond-> iv (nil? (:name iv)) (assoc :name (sub/var-simple-name v)))])
          {:keys [nodes rels]} (assemble/emit-instances (vec roots))
          back   (into {} (map (fn [[o n]] [n o])) renames)
          out    (group-by (comp second :rel/from) rels)
          node   (reduce (fn [m n] (update m (:entity/id n) merge n)) {} nodes)]
      (into {}
            (for [[id rs] out
                  :let [n (get node id)]
                  :when (and n (some #(back (second (:rel/to %))) rs))
                  :let [before (mapv (fn [r] (let [[k to] (:rel/to r)]
                                               (if-let [o (back to)] (assoc r :rel/to [k o]) r)))
                                     rs)
                        n      (dissoc n :digest/self :digest/with-doc :digest/before)
                        now    (assemble/node-digest n rs)]]
              [id (into {} (for [d (distinct [(assemble/node-digest n before)
                                              (assemble/node-digest n before {:doc? true})
                                              (assemble/node-digest n before {:before? true})])
                                 :when (not= d now)]
                             [d now]))])))))
