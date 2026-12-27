(ns fukan.cozo.build
  "The NATIVE build: assemble InstanceValues straight into a Cozo substrate. Dedup nodes
   by `:entity/id` (value-identity) and rels by `:rel/id`, assign integer eids, and resolve
   `:rel/from`/`:rel/to` lookup-refs — then write the datoms through the shared
   `mirror/load-datoms`. Eids are opaque (assigned here); every query is name-based."
  (:require [clojure.string]
            [fukan.canvas.core.assemble :as assemble]
            [fukan.canvas.core.attribute :as attribute]
            [fukan.canvas.core.structure :as structure]
            [fukan.canvas.core.substrate :as sub]
            [fukan.canvas.core.reflect :as grammar]
            [fukan.cozo.db :as db]
            [fukan.cozo.mirror :as mirror]))

(defn- roots-of
  "`[id InstanceValue]` roots for `vars`, mirroring assemble-vars' identity rule:
   a named entity authored without a name takes the var's simple name; identity is
   the content key (values) or the var-id (named)."
  [vars]
  (for [v vars]
    (let [iv0 (deref v)
          iv  (if (and (not (:value? iv0)) (nil? (:name iv0)))
                (assoc iv0 :name (sub/var-simple-name v))
                iv0)
          id  (if (:value? iv) (sub/value-content-key iv) (sub/var-id v))]
      [id iv])))

(defn- written
  "A node map as the store holds it: each slot under the structure that declares it
   (`attribute/stored-node`). The last thing done to a node before it is written, so its digest and
   its id are over what its author wrote."
  [node]
  (attribute/stored-node structure/structure-by-tag node))

(defn- maps->datoms
  "Node/rel maps → `[eid attr v]` datoms. Dedups nodes by `:entity/id` (merging their maps —
   value-identity) and rels by `:rel/id`, assigns disjoint integer eids from `offset` (nodes then
   rels), and resolves each `[:entity/id id]` ref to its eid."
  [nodes rels offset]
  (let [node-by-id (reduce (fn [m n] (update m (:entity/id n) merge n)) {} nodes)
        rel-by-id  (reduce (fn [m r] (assoc m (:rel/id r) r)) {} rels)
        n-nodes    (count node-by-id)
        node-eid   (zipmap (keys node-by-id) (map #(+ offset %) (range)))
        rel-eid    (zipmap (keys rel-by-id) (map #(+ offset n-nodes %) (range)))
        ref->eid   (fn [v] (if (and (vector? v) (= :entity/id (first v))) (node-eid (second v)) v))]
    ;; KEEP :entity/id / :rel/id as datoms (the mirror stores them) — readers like the grammar
    ;; print-dual's laws-of join on :entity/id; dropping them silently broke the grammar dual.
    (concat
     (for [[id n] node-by-id, [a v] (written n) :when (some? v)]
       [(node-eid id) a v])
     (for [[id r] rel-by-id, [a v] r]
       [(rel-eid id) a (ref->eid v)]))))

(declare refuse-dangling! refuse-id-collisions!)

(defn- emit-refused
  "`[id InstanceValue]` roots → the assembler's `{:nodes :rels}` maps, REFUSED (thrown, before
   anything is written) when two distinct roots share an id or a relation end names an id no node
   has. The one path every instance build takes into the substrate."
  [id+ivs]
  (let [roots (vec id+ivs)
        _     (refuse-id-collisions! roots)
        {:keys [nodes rels] :as emitted} (assemble/emit-instances roots)]
    (refuse-dangling! nil nodes rels)
    emitted))

(defn- instances->datoms
  "`[id InstanceValue]` roots → a seq of `[eid attr v]` datoms (`emit-refused` + `maps->datoms`)."
  [id+ivs]
  (let [{:keys [nodes rels]} (emit-refused id+ivs)]
    (maps->datoms nodes rels 0)))

(defn ^{:malli/schema [:=> [:cat [:vector :any]] :CozoDb]}
  vars->cozo
  "Build a Cozo substrate natively from instance-bearing `vars`:
   roots → native datoms → `mirror/load-datoms`. Returns the open Cozo db."
  [vars]
  (mirror/load-datoms (instances->datoms (roots-of vars))))

(defn ^:test-support fact-vars->cozo
  "Build a Cozo substrate from `design-vars` plus `fact-vars` STAMPED fact-stratum (via
   `sub/stamp-stratum`, the build's own primitive) — the test analog of `model->cozo`'s canvas +
   extraction merge, for synthesizing a fact-side node without running an extractor. Provenance is a
   BUILD-time decision here (which vars are fact), never an authoring slot. Returns the open db."
  [design-vars fact-vars]
  (mirror/load-datoms
   (instances->datoms
    (concat (roots-of design-vars)
            (map (fn [[id iv]] [id (sub/stamp-stratum iv)]) (roots-of fact-vars))))))

(defn ^{:malli/schema [:=> [:cat [:vector :any]] :CozoDb]}
  instances->cozo
  "Build a Cozo substrate from explicit `[id InstanceValue]` roots (code-EMITTED instances,
   not interned vars) — the cozo analog of `assemble/assemble-instances`. Returns the open db."
  [id+ivs]
  (mirror/load-datoms (instances->datoms id+ivs)))

(defn ^{:malli/schema [:=> [:cat [:vector :any] [:vector :any]] :CozoDb]}
  maps->cozo
  "Build a Cozo substrate directly from raw node/rel datom-MAPS (not InstanceValues) — the
   cozo analog of `(-> (sub/create) (d/db-with node-maps) (d/db-with rel-maps))`, the
   low-level entry for hand-building a substrate (e.g. a test exercising a rule in isolation).
   Dedups + resolves `[:entity/id id]` refs via `maps->datoms`, then loads. Returns the open db."
  [node-maps rel-maps]
  (refuse-dangling! nil node-maps rel-maps)
  (mirror/load-datoms (maps->datoms node-maps rel-maps 0)))

(defn ^:test-support tx-maps->cozo
  "Build a Cozo substrate from one seq of Datomic-style transaction MAPS, replicating tempid +
   unique-identity semantics: nodes merge by `:entity/id` (rels by `:rel/id`, last-wins), each
   `:db/id` tempid resolves to its merged eid, and `:rel/from`/`:rel/to` values (a tempid or an
   `[:entity/id id]` lookup-ref) resolve to eids. Lets a test hand-build a substrate with tempid
   wiring. Returns the open Cozo db."
  [tx-maps]
  (let [rels      (filter :rel/id tx-maps)
        nodes     (remove :rel/id tx-maps)
        nkey      (fn [n] (if (contains? n :entity/id) [:id (:entity/id n)] [:tmp (:db/id n)]))
        merged    (reduce (fn [m n] (update m (nkey n) merge n)) {} nodes)
        node-keys (vec (keys merged))
        key->eid  (zipmap node-keys (range))
        n-nodes   (count node-keys)
        rel->eid  (zipmap rels (map #(+ n-nodes %) (range)))
        tmp->eid  (into {} (for [n nodes :when (:db/id n)] [(:db/id n) (key->eid (nkey n))]))
        id->eid   (into {} (for [[[t v] e] key->eid :when (= t :id)] [v e]))
        resolve   (fn [v] (cond (and (vector? v) (= :entity/id (first v))) (id->eid (second v))
                                (integer? v)                               (tmp->eid v)
                                :else                                      v))
        dangling  (for [r rels, end [:rel/from :rel/to]
                        :let [v (end r)]
                        :when (and (some? v) (nil? (resolve v)))]
                    {:from (:rel/from r) :slot (:rel/kind r) :missing v})]
    (when (seq dangling)
      (throw (ex-info (str "the build refuses " (count dangling) " relation(s) naming a node that does not exist")
                      {:refused :dangling-reference :dangling (vec dangling)})))
    (mirror/load-datoms
     (concat
      (for [[k attrs] merged, [a v] (written (dissoc attrs :db/id)) :when (some? v)] [(key->eid k) a v])
      (for [r rels, [a v] (dissoc r :db/id)] [(rel->eid r) a (if (#{:rel/from :rel/to} a) (resolve v) v)])))))

(defn- collect
  "Every instance-bearing interned var across the (already-required) `ns-syms`."
  [ns-syms]
  (for [ns-sym ns-syms
        [_ v]  (ns-interns ns-sym)
        :when  (sub/instance-value? (deref v))]
    v))

(defn ^{:malli/schema [:=> [:cat [:vector :symbol]] :CozoDb]}
  nss->cozo
  "Build a Cozo substrate natively from the instance-vars of the (already-loaded)
   `ns-syms` — the namespace-scan entry to `vars->cozo`. Returns the open Cozo db."
  [ns-syms]
  (vars->cozo (collect ns-syms)))

(defn- max-eid
  "The maximum integer eid currently in `cdb` (-1 when empty) — the offset base for additive inserts.
   NB the aggregate goes in the rule HEAD (`?[max(e)]`); `mx = max(e)` in the body does NOT aggregate."
  [cdb]
  (or (ffirst (db/q cdb "alle[e] := *t_int[e, _, _]
alle[e] := *t_str[e, _, _]
alle[e] := *t_bool[e, _, _]
?[max(e)] := alle[e]"))
      -1))

(defn- refuse-dangling!
  "Throw, before anything is written, when a relation in `rels` names an `:entity/id` that is
   neither in `ids` nor a node of `nodes`. Names the referring node, the slot and the missing id of
   each — a dangling end used to load as a relation to nothing, and read as no relation at all."
  [ids nodes rels]
  (let [known    (into (set ids) (map :entity/id) nodes)
        end-id   (fn [v] (when (and (vector? v) (= :entity/id (first v))) (second v)))
        dangling (for [r rels, end [:rel/from :rel/to]
                       :let [id (end-id (end r))]
                       :when (and id (not (known id)))]
                   {:from (end-id (:rel/from r)) :slot (:rel/kind r) :missing id})]
    (when (seq dangling)
      (throw (ex-info (str "the build refuses " (count dangling) " relation(s) naming a node that does not exist: "
                           (->> dangling
                                (take 5)
                                (map (fn [{:keys [from slot missing]}]
                                       (str from " " slot " → " missing)))
                                (clojure.string/join "; ")))
                      {:refused :dangling-reference :dangling (vec dangling)})))))

(defn- refuse-id-collisions!
  "Throw, before anything is written, when two distinct `[id InstanceValue]` roots share an id —
   the build would otherwise merge them into one node, silently. Two `^:value` roots sharing one
   are exempt: for a value, equal content is one node, which is what its id means."
  [roots]
  (let [label      (fn [iv] (str "(" (some-> (:tag iv) name) (when (:name iv) (str " " (:name iv))) ")"))
        collisions (for [[id group] (group-by first roots)
                         :let [ivs (distinct (map second group))]
                         :when (and (< 1 (count ivs)) (not (every? :value? ivs)))]
                     {:id id :roots (mapv label ivs)})]
    (when (seq collisions)
      (throw (ex-info (str "the build refuses " (count collisions) " id(s) shared by distinct roots: "
                           (->> collisions
                                (take 5)
                                (map (fn [{:keys [id roots]}] (str id " — " (clojure.string/join " and " roots))))
                                (clojure.string/join "; ")))
                      {:refused :id-collision :collisions (vec collisions)})))))

(defn- grammar-tags
  "The structure tags in use in `cdb`, as reflection takes them."
  [cdb]
  (map (comp keyword first) (db/q cdb "?[t] := *t_str[_, 'structure/of', t]")))

(defn- refuse-onto-held!
  "Throw, before anything is written, when `{:nodes :rels}` maps (the reflected grammar, or folded
   instances) cannot be written onto nodes already held, given as `{entity/id → stored
   :digest/self}`: a relation end naming an id neither held nor among the maps (the set
   `insert-onto` resolves against), or a node REUSING a held id with other content — reuse is meant
   for a `^:value` held already, whose content is its id; anything else would merge two nodes and
   leave the held node's digest describing less than it then holds. The one gate every write onto
   held nodes passes."
  [held {:keys [nodes rels]}]
  (refuse-dangling! (keys held) nodes rels)
  (let [out        (group-by (comp second :rel/from) rels)
        by-id      (reduce (fn [m n] (update m (:entity/id n) merge n)) {} nodes)
        collisions (for [[id n] by-id
                         :when (contains? held id)
                         :when (not= (held id) (assemble/node-digest n (get out id [])))]
                     {:id id :roots ["(held node)" (str "(reflected " (some-> (:structure/of n) name) ")")]})]
    (when (seq collisions)
      (throw (ex-info (str "the build refuses " (count collisions) " reflected node(s) reusing a held id with other content: "
                           (clojure.string/join "; " (map :id (take 5 collisions))))
                      {:refused :id-collision :collisions (vec collisions)})))))

(defn- insert-onto
  "Write `{:nodes :rels}` maps (the reflected grammar, or folded instances) into `cdb`, UPSERTING by
   `:entity/id`: a node whose id already exists (a `^:value` Schema shared with the model) REUSES
   that eid and is written nothing — `refuse-onto-held!` has held its content to be what is stored,
   edges included — while the genuinely new nodes take fresh eids above the current max, each
   stamped with its `:digest/self` (`assemble/node-digest`, recomputed whether or not the assembler
   stamped it). Refuses before writing what `refuse-onto-held!` refuses. Returns `cdb`."
  [cdb {:keys [nodes rels] :as grammar}]
  (let [exist    (into {} (db/q cdb "?[id, e] := *t_str[e, 'entity/id', id]"))   ; existing {entity/id → eid}
        held     (into (zipmap (keys exist) (repeat nil))
                       (db/q cdb "?[id, d] := *t_str[e, 'entity/id', id], *t_str[e, 'digest/self', d]"))
        _        (refuse-onto-held! held grammar)
        out      (group-by (comp second :rel/from) rels)
        by-id    (reduce (fn [m n] (update m (:entity/id n) merge n)) {} nodes)
        new-ids  (vec (remove exist (keys by-id)))
        base     (inc (max-eid cdb))
        new-eid  (zipmap new-ids (map #(+ base %) (range)))
        node-eid (merge exist new-eid)                                          ; reused (model) + new (grammar)
        rel-by-id (reduce (fn [m r] (assoc m (:rel/id r) r))
                          {} (remove #(exist (second (:rel/from %))) rels))   ; a reused node's edges are held already
        rel-eid  (zipmap (keys rel-by-id) (map #(+ base (count new-ids) %) (range)))
        ref->eid (fn [v] (if (and (vector? v) (= :entity/id (first v))) (node-eid (second v)) v))
        stamped  (fn [id] (assemble/stamped (by-id id) (get out id [])))]
    (mirror/insert-datoms
     cdb
     (concat (for [id new-ids, [a v] (written (stamped id)) :when (some? v)] [(new-eid id) a v])
             (for [[id r] rel-by-id, [a v] r] [(rel-eid id) a (ref->eid v)])))))

(defn ^:test-support fold-vars->cozo
  "Add the instance-bearing `vars` to an already-built Cozo db `cdb`: assembled, then written
   through `insert-onto` as the grammar is — a var-ref to an entity already in `cdb` REUSES its
   eid, a genuinely-new node takes a fresh one. Returns `cdb`."
  [cdb vars]
  (insert-onto cdb (assemble/emit-instances (roots-of vars))))

(defn ^{:malli/schema [:=> [:cat :CozoDb :any] :CozoDb]}
  with-grammar
  "Reflect the model's grammar into the already-built Cozo db `cdb`. UPSERT by `:entity/id`: a
   reflected node whose id already exists (a `^:value` Schema shared with the model) REUSES that
   eid; only the genuinely-new grammar nodes (Structure/Vocabulary/Law) take fresh eids above the
   current max, each stamped with its `:digest/self`. Then every (new) grammar rel resolves its refs
   and inserts. Returns `cdb`."
  [cdb extra-seeds]
  (insert-onto cdb (grammar/reflect (grammar-tags cdb) extra-seeds)))

(defn- in-plane
  "`iv`, and every non-value instance nested in it, labelled as belonging to `plane`. A `^:value`
   node is left alone for the reason `stamp-stratum` leaves it: equal values are one node, on
   whichever planes they occur."
  [plane iv]
  (if (:value? iv)
    iv
    (-> iv
        (update :scalars assoc sub/plane-attr plane)
        (update :clauses
                (fn [cs]
                  (mapv (fn [c]
                          (update c :targets
                                  (fn [ts] (mapv #(if (sub/instance-value? %) (in-plane plane %) %) ts))))
                        cs))))))

(defn- roots->cozo
  "`[id InstanceValue]` roots → one native Cozo substrate with the grammar reflected, reflection
   seeded with `ns-syms`. EVERY refusal runs before the first write: the roots' (`emit-refused`),
   reflection itself (a throw there is thrown before the model is loaded), and the grammar's
   against the model it is written onto (`refuse-onto-held!`). The one build path that reflects,
   so no route can load a model and refuse its grammar after. Returns the open Cozo db."
  [roots ns-syms]
  (let [{:keys [nodes rels]} (emit-refused roots)
        ;; reflected from the ASSEMBLED tags — the ones the db is about to hold
        grammar (grammar/reflect (sort-by #(subs (str %) 1) (distinct (keep :structure/of nodes)))
                                 ns-syms)
        ;; the grammar refused against exactly the nodes its writer resolves against: the
        ;; model's and its own (`insert-onto`); the model's own were refused by `emit-refused`
        _       (refuse-onto-held! (into {} (map (juxt :entity/id :digest/self)) nodes) grammar)
        cdb     (mirror/load-datoms (maps->datoms nodes rels 0))]
    (insert-onto cdb grammar)))

(defn ^:test-support plane-vars->cozo
  "Build a Cozo substrate from `design-vars` plus, for each `[label vars]` of `planes`, those vars
   produced on that plane — stamped and labelled as `model->cozo` stamps a producer's roots, so a
   test can place a node on a plane without running a producer. Returns the open db, grammar
   reflected."
  [design-vars planes]
  (roots->cozo (concat (roots-of design-vars)
                       (for [[plane vars] planes, [id iv] (roots-of vars)]
                         [id (in-plane plane (sub/stamp-stratum iv))]))
               nil))

(defn- model-size
  "What the built model holds, as the stats keep it (`db/with-stats`): `:datoms` per stored relation, and `:nodes` per structure tag — the inputs every cost is a
   function of, so a cost that grew can be read against what it grew over."
  [cdb]
  {:datoms (into (sorted-map)
                 (for [b ["t_int" "t_str" "t_bool"]]
                   [b (or (ffirst (db/q cdb (str "?[count(e)] := *" b "[e, a, v]"))) 0)]))
   :nodes  (into (sorted-map) (db/q cdb "?[t, count(e)] := *t_str[e, 'structure/of', t]"))})

(defn ^{:malli/schema [:=> [:cat [:vector :symbol] :map] :CozoDb]}
  model->cozo
  "Native FULL build: the instance-vars of canvas `ns-syms` + the
   extraction `{:roots :planes}` facts → one native Cozo substrate, and the grammar reflected.
   Assembling canvas + extraction roots in one native pass resolves ALL cross-refs — including the
   extracted `:calls` graph, wired as natural-key `Ref`s — without a union/merge or a post-build
   pass: whatever a producer knows, it supplies as roots. Returns the open Cozo db.

   REFUSES, by throwing before anything is written, a build in which two distinct roots share an
   `:entity/id` (unless both are `^:value`s) or a relation end names an id no node has: either
   used to load silently, as one merged node or as a relation to nothing.

   Under `db/with-stats` its wall clock is the `:build` phase and what it built is the stats'
   `:model` (`model-size`)."
  [ns-syms {:keys [roots planes]}]
  (let [cdb (db/timed
             :build
             (fn []
               (let [roots (vec (concat (roots-of (collect ns-syms))
                                        ;; provenance is the KERNEL's: every non-value node arriving
                                        ;; through the extraction plug-point is stamped fact-stratum
                                        ;; HERE — extractors no longer hand-stamp
                                        ;; (`sub/stamp-stratum` skips ^:value targets)
                                        (map (fn [[id iv]] [id (sub/stamp-stratum iv)]) roots)
                                        ;; facts arriving under a PLANE are stamped the same way and
                                        ;; labelled with it. The label is whatever the composition
                                        ;; named; nothing here reads it.
                                        (for [[plane rs] planes, [id iv] rs]
                                          [id (in-plane plane (sub/stamp-stratum iv))])))]
                 ;; seed reflection with EVERY canvas ns (as build-model does) so a zero-instance
                 ;; law-holder stratum still reflects; every refusal runs before the first write
                 ;; (`roots->cozo`)
                 (roots->cozo roots ns-syms))))]
    (when (db/stats?) (db/record! [:model] (constantly (model-size cdb))))
    cdb))
