(ns fukan.canvas.core.assemble
  "The assembler: walk authored InstanceValues → plain node/rel datom-maps (stamp identity,
   resolve refs, recurse into inline values). The maps are engine-neutral; the native Cozo build
   (`fukan.cozo.build`) writes them to the substrate."
  (:require [fukan.canvas.core.substrate :as s]))

;; ── assembler: instance-vars → stamp identity → resolve refs → node/rel maps ──

(defn- node-id [iv owner-id path]
  ;; a named entity uses its var-id (passed in for top vars); a ^:value uses its
  ;; content key; an anonymous inline entity uses an owner-path id.
  (if (:value? iv) (s/value-content-key iv) (str owner-id "#" path)))

(defn- node-map [id iv]
  (cond-> (merge {:entity/id id :structure/of (:tag iv)} (:scalars iv))
    (:name iv) (assoc :entity/name (:name iv))
    (:doc iv)  (assoc :entity/doc (:doc iv))))

(declare walk)

(defn- target-id+walk
  "Resolve a clause target to an id, walking inline values to also emit their nodes/rels.
   Returns [id nodes rels]."
  [t owner-id rk idx nodes rels]
  (cond
    (var? t)              [(s/var-id t) nodes rels]
    (s/ref? t)            [(:id t) nodes rels]   ; a natural-key reference — the node arrives via its own root
    (s/instance-value? t) (let [id (node-id t owner-id (str (name rk) "/" idx))
                                [ns rs] (walk t id nodes rels)]
                            [id ns rs])
    :else (throw (ex-info (str "unresolvable target " (pr-str t)) {:rk rk}))))

(defn- walk
  "Emit `iv` (already assigned `id`): conj its node-map and its reified relations,
   recursing into inline-value targets. Returns [nodes rels].

   The per-slot index runs ACROSS clauses (`(child a) (child b)` orders like
   `(child a b)`): sequence slots (:many/:some) record it as `:rel/order` and keep
   duplicate targets distinct; a :set slot's rel-id omits it, so duplicate targets
   collapse to one relation."
  [iv id nodes rels]
  (let [nodes (conj nodes (node-map id iv))
        [nodes rels _]
        (reduce
         (fn [acc {:keys [rk labels targets card]}]
           (reduce
            (fn [[nodes rels counters] [i t]]
              (let [n     (get counters rk 0)
                    [tid nodes rels] (target-id+walk t id rk n nodes rels)
                    label (when labels (nth labels i nil))]
                [nodes
                 (conj rels (cond-> {:rel/id   (if (= card :set)
                                                 (str id "|" (name rk) "|" tid)
                                                 (str id "|" (name rk) "|" n "|" tid))
                                     :rel/from [:entity/id id] :rel/kind rk
                                     :rel/to   [:entity/id tid]}
                              label                 (assoc :rel/label label)
                              (#{:many :some} card) (assoc :rel/order n)))
                 (assoc counters rk (inc n))]))
            acc
            (map-indexed vector targets)))
         [nodes rels {}]
         (:clauses iv))]
    [nodes rels]))

(def ^:private digest-attr
  "Where a node's own content digest is stored. Outside `:val/`, so no law, print-dual or
   description reads it as something an author wrote."
  :digest/self)

(def ^:private with-doc-attr
  "Where a node's digest WITH its docstring is stored, for a node whose own digest leaves the
   docstring out and that has one — the digest every node had before docstrings left digests
   (`node-digest`'s `:doc?`). A record traced at it was traced at this node's whole content, doc
   included, so it is current exactly as one traced at `:digest/self` is; the fabric reads it so
   (`fabric-digest-current`), and records age onto `:digest/self` as they are written again."
  :digest/with-doc)

(def ^:private before-attr
  "Where a node's EARLIER digest is stored: the one it had before its producer took in more of its
   source. A producer that widens `:digest/source` hands the narrower one along as
   `:digest/source-before`, and this is the node's digest with that in its place. A record traced
   at it read everything the digest then covered and none of that has moved, so it is current
   (`fabric-digest-current`); one written now is traced at `:digest/self` and moves with the rest
   too. So widening what a digest covers asks nothing to be judged again."
  :digest/before)

;; ── the content digest: the one function that says what a node's content is ──

(defn- canonical-value
  "A node- or rel-map value as the substrate will hold it, as `[kind text]`, so a digest taken over
   the map before it is written equals one taken over what is read back: a keyword is its name
   without the colon and any compound value its printed form, exactly as the mirror stores them.
   Where `refs?` (a RELATION's attributes, which the build resolves), a `[:entity/id id]` reference
   is the id it names — the eid the build resolves it to is an accident of assembly order and no
   part of content. A node's own scalar is never a reference: the build writes it as it is, so a
   vector there counts whole, by its printed form."
  [refs? v]
  (cond
    (and refs? (vector? v) (= :entity/id (first v))) ["r" (pr-str (second v))]
    (boolean? v)                                     ["b" (str v)]
    (integer? v)                                     ["i" (str v)]
    (string? v)                                      ["s" v]
    (keyword? v)                                     ["s" (subs (str v) 1)]
    :else                                            ["s" (pr-str v)]))

(defn- put!
  "Append `s` to `sb` length-prefixed, so no text a value holds can be read as a boundary."
  [^StringBuilder sb ^String s]
  (-> sb (.append (.length s)) (.append \:) (.append s)))

(defn- canonical-attrs
  "The attributes of `m` outside `skip`, in attribute-name order, as one length-prefixed string of
   name, kind and value (`canonical-value`, reading references only where `refs?`). A nil value is
   no attribute — the build writes none."
  [m skip refs?]
  (let [sb (StringBuilder.)]
    (doseq [[a v] (sort-by first (keep (fn [[a v]] (when (and (some? v) (not (skip a)))
                                                   [(subs (str a) 1) v]))
                                     m))
            :let [[kind text] (canonical-value refs? v)]]
      (put! sb a) (put! sb kind) (put! sb text))
    (.toString sb)))

(defn- doc-counts?
  "Whether `node`'s docstring is part of its content: it is when its sort is a statement sort,
   whose docstring IS what it says (`substrate/statement-sort?`)."
  [node]
  (s/statement-sort? (:structure/of node)))

(defn ^{:malli/schema [:=> [:cat :map [:vector :map] [:? [:map [:doc? {:optional true} :boolean] [:before? {:optional true} :boolean]]]] :string]}
  node-digest
  "The SHA-256, as lowercase hex, of one node's CONTENT: every attribute `node` holds except its
   `:entity/id`, its own `:digest/self`, `:digest/with-doc` and `:digest/before` (a `:digest/source` counts) and —
   unless its sort is a statement sort — its `:entity/doc`, and its outgoing `rels`, each counted
   once per `:rel/id` by every attribute it holds except `:rel/id` and `:rel/from` — but those of a
   slot declared `{:digest false}` (`substrate/undigested-slot?`), which counts nowhere.

   A DOCSTRING CARRIES NO WEIGHT (doc/STACK.md §10): it is presentation, so rewording one moves no
   digest and asks nothing to be judged again. A statement sort's docstring is the exception
   because it is not presentation — a claim's docstring is its statement. `{:doc? true}` counts
   the docstring whatever the sort: the digest as it was before docstrings left digests, which the
   build stores beside the digest where the two differ (`with-doc-attr`). `{:before? true}` counts
   the `:digest/source-before` a producer handed along in place of its `:digest/source`, and
   otherwise that attribute counts nowhere: the digest as it was before the source digest took in
   more (`before-attr`).

   A relation's target counts by its id, so a node's digest moves with what it holds and not
   with what the nodes it points at hold — except that a `^:value` target's id IS its content.
   Taken over the substrate's encoding (`canonical-value`), so the digest stored at build is the
   one a reader recomputes from the stored datoms. The one function that computes a node's
   digest."
  ([node rels] (node-digest node rels {}))
  ([node rels {:keys [doc? before?]}]
  (let [sb   (StringBuilder.)
        node (cond-> node (and before? (:digest/source-before node))
                          (assoc :digest/source (:digest/source-before node)))]
    (put! sb (canonical-attrs node (cond-> #{:entity/id digest-attr with-doc-attr before-attr :digest/source-before}
                                     (not (or doc? (doc-counts? node))) (conj :entity/doc))
                              false))
    (doseq [r (sort (map #(canonical-attrs % #{:rel/id :rel/from} true)
                         (vals (into {} (comp (remove #(s/undigested-slot? (:structure/of node) (:rel/kind %)))
                                              (map (juxt :rel/id identity)))
                                     rels))))]
      (put! sb r))
    (.formatHex (java.util.HexFormat/of)
                (.digest (java.security.MessageDigest/getInstance "SHA-256")
                         (.getBytes (.toString sb) "UTF-8"))))))

(defn ^{:malli/schema [:=> [:cat :map [:vector :map]] :map]}
  stamped
  "`node` carrying its `:digest/self` (`node-digest` over it and its outgoing `rels`) and, where
   that leaves a docstring out, its `:digest/with-doc`, and where its producer widened its source
   digest, its `:digest/before` — always computed here, a digest the
   map arrived with replaced, never trusted."
  [node rels]
  (let [n (dissoc node digest-attr with-doc-attr before-attr)
        d (node-digest n rels)]
    (cond-> (assoc n digest-attr d)
      (and (:entity/doc n) (not (doc-counts? n)))
      (assoc with-doc-attr (node-digest n rels {:doc? true}))
      (:digest/source-before n)
      (assoc before-attr (node-digest n rels {:before? true})))))

(defn- stamp-digests
  "Every node map in `nodes` carrying `:digest/self` (and `:digest/with-doc` and `:digest/before`, `stamped`) — over the
   map and its outgoing relations among `rels`, always computed here (a `:digest/self` the map arrived with is
   replaced, never trusted), taken once per id: the maps one id is emitted as (a `^:value` met many
   times, the inline children it carries) are one node's, and are merged into one."
  [nodes rels]
  (let [out (group-by (comp second :rel/from) rels)
        by-id (reduce (fn [m n] (update m (:entity/id n) merge n)) {} nodes)
        digests (memoize (fn [id] (select-keys (stamped (by-id id) (get out id []))
                                               [digest-attr with-doc-attr before-attr])))]
    (mapv #(merge (dissoc % digest-attr with-doc-attr before-attr) (digests (:entity/id %))) nodes)))

(defn ^{:malli/schema [:=> [:cat [:vector :any]] :any]}
  emit-instances
  "Walk explicit `[id InstanceValue]` roots into `{:nodes [...] :rels [...]}` maps
   WITHOUT transacting — for builders that merge into an EXISTING db (e.g. the
   grammar reflector). Inline-value children get owner-path / content-key ids, so
   value dedup holds across separate emits into one db. Every node map carries its
   `:digest/self` (`node-digest`)."
  [id+ivs]
  (let [[nodes rels] (reduce (fn [[nodes rels] [id iv]] (walk iv id nodes rels))
                             [[] []]
                             id+ivs)]
    {:nodes (stamp-digests nodes rels) :rels rels}))
