(ns fukan.fabric.liveness
  "The LIVENESS reading — what `fukan.cli liveness` prints. A printer over the calculus, like
   `describe` is over the declaration: it decides nothing the calculus does not, and it is never a
   law.

   The answer, as data:

     {:nodes  [{:node :name :kind :species :level :status :root-cause :why} …]   ; every wanted or moot node
      :units  [{:unit :name :activated :exposed :reoriented} …]
      :generics [{:generic :holder :doc :instances :source :formed :compound} …]
      :decisions [{:decision :question :status :due :revisit} …]
      :flags  {:unassigned :compound :unformed :irrelevant :orphans :computed-unanswered :unaccounted :unread
               :unresolved :unallocated :accepted-relies :cited-premises :retired :unfit-requirements}
      :laws   [{:structure :law :key :vars :offenders} …]   ; the fabric's laws this model breaks — `laws`
      :counts {…}
      :at-stake {…}}   ; only when a change is asked about (`:changed`) — `at-stake`

   `:status` is `:live`, `:due` or `:moot`. A due node says WHY: `:compound`, `:failed`,
   `:rebutted` (naming the rebuttals), `:premise-not-met` (naming the justification and the
   premises), `:no-valid-evidence`, `:argument-not-met` (naming the justifications for it whose own verdict
   does not stand — unjudged, failed or rebutted — so the argument is what to judge; a guarantee or
   requirement with no valid evidence carries it beside `:no-valid-evidence`, and it takes the place
   of `:unaccepted` for a rely an argument is made for), `:unaccepted` (an assumption no
   justification targets and no one accepted), `:broken` (a world assumption whose latest truth evidence fails — its watch tripped),
   `:unanswered` (a computed claim no rule answers).

   A claim row's `:species` is its statement type (`:guarantee`, `:rely`, `:assumption` — a world
   assumption — or `:requirement`), or `:claim` for a bare one typed by its `:kind` alone.
   `:decisions` lists every `Decision`: `:standing` or `:superseded`, whether something it
   introduced is `:due`, and the world assumptions it bets on that are not met (`:revisit`). `:root-cause` says whether its
   failure is its own (§8.5). A claim read from perspectives carries `:perspectives`, their ids, and
   its `:footprint` is traced from them. An instance of a generic carries `:instance-of`, and its
   footprint holds the generic. Read with code, every claim row says whether its footprint holds
   any code (`:realized`): an instance of an element not built yet is due like any claim, and no
   judge has anything to rule on until its code exists. An instance's form is its generic's, so
   `:unformed` names the generic (`:generic true`), never each of its instances.

   A justification row's `:status` is `:rebutted` (an open rebuttal aims at it), `:holds` or
   `:unjudged`; it carries `:failed true` when its own latest valid truth evidence fails — refuted,
   which a `:rebutted` row alone does not tell from challenged and unproven.

   Built without code (no `--src`), a claim that reads a node of the code plane has nothing to read:
   it is reported `:unread` — never `:due` — and listed under that flag.

   The flags are READINGS in this phase, never laws: unassigned, compound and unformed claims, L10
   relevance, orphan ledger records; requirements nothing below answers for (`:unallocated`) or
   that state no fit (`:unfit-requirements`), relies met only by acceptance (`:accepted-relies`),
   claims citing another claim in brackets in their own text, a premise no argument states
   (`:cited-premises`, each `{:claim :cites [id]}`), and what only superseded decisions introduced
   (`:retired`). An unformed claim carries the MECHANICAL SIGNS a form judge
   would look at — several sentences, clauses joined by a conjunction — computed from its text,
   never a verdict.

   `:laws` is a reading too: every law of a structure the fabric tier declares (`fukan.fabric.*`),
   evaluated over this model — the design, the code, the ledger, the facts and what the producers
   minted (generic instances, the players roles found) — which `check`, reading the design and
   the code alone, never sees. A row names a law this model breaks and its offenders (`:vars`
   says which column is which); a law that could not be decided is a row with `:undecided` — how
   (`:compile`, `:evaluate`, `:over-budget`, `:error`) — and `:reason`. Never a refusal: it does
   not move the verb's exit code (`quiet?`). `:counts` carries `:laws` (laws broken) and
   `:laws-undecided`."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [fukan.canvas.core.assemble :as assemble]
            [fukan.canvas.core.substrate :as sub]
            [fukan.canvas.ingestion.canvas-source :as canvas-source]
            [fukan.cozo.db :as db]
            [fukan.cozo.law :as law]
            [fukan.cozo.query :as cq]
            [fukan.model.extraction :as extraction]
            [fukan.model.pipeline :as pipeline]
            [fukan.fabric]
            [fukan.fabric.claim :as claim]
            [fukan.fabric.generic :as generic]
            [fukan.fabric.role :as role]
            [fukan.fabric.calculus :as calculus]
            [fukan.fabric.facts :as fabric-facts]
            [fukan.fabric.ledger :as ledger]))

;; ── building the model ───────────────────────────────────────────────────────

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
          owned (into #{ledger/plane "code" generic/plane role/plane} (keys (:planes code)))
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

;; ── reading the calculus ─────────────────────────────────────────────────────

(defn- q
  "`query` over `db`. Its `%` is bound to no rules of its own: the vocabulary's are in every
   program already, and handing them over again only compiled the whole vocabulary into each one."
  [db query & args]
  (apply cq/q query db [] args))

(def ^:private strata
  "The calculus's relations the reading asks about or builds on, in dependency order: each is
   derived once per reading and held (`cq/with-held`), rather than once per question. Without it
   every status the report reads derived `wanted`, `met` and the realization join from nothing
   again — about forty times a reading."
  '[fabric-resolves fabric-realizes-link fabric-claim-owner fabric-latest fabric-holds fabric-open
    fabric-rebutted fabric-disputed fabric-obligation fabric-wanted fabric-met fabric-met-ob
    fabric-wanted-ob fabric-due fabric-rootcause fabric-due-ob fabric-rootcause-ob fabric-moot])

(defn- one
  "Every eid in the unary tier relation §9.5 names `rel`."
  [db rel]
  (set (map first (q db (vec (concat '[:find ?x :in $ % :where]
                                     [(list (calculus/relation rel) '?x)]))))))

(defn- two
  "Every `[l c]` in the binary tier relation §9.5 names `rel`."
  [db rel]
  (set (q db (vec (concat '[:find ?l ?c :in $ % :where]
                          [(list (calculus/relation rel) '?l '?c)])))))

(defn- grouped
  "The rows of `query` as `{first-col #{second-col}}`."
  [rows]
  (reduce (fn [m [k v]] (update m k (fnil conj #{}) v)) {} rows))

(def ^:private sentence-break #"[.!?]\s+(?=\p{Lu})")
(def ^:private conjunction #"(?i)(,\s*(and|but|so|or)\s)|(;\s)|(\s(and|but)\s)")

(defn ^{:malli/schema [:=> [:cat [:maybe :string]] [:vector :keyword]]}
  form-signs
  "The mechanical signs of a compound statement in `text`: `:several-sentences`,
   `:conjunction`. Signs for a judge to look at — never a verdict."
  [text]
  (let [t (str/trim (or text ""))]
    (cond-> []
      (re-find sentence-break t) (conj :several-sentences)
      (re-find conjunction t)    (conj :conjunction))))

(defn- cited-premises
  "Which of `statements` (claims and generics) cite another of them in brackets in their own text:
   `[{:claim :cites [id]}]`, by claim. A bracketed word naming no statement is no citation."
  [statements]
  (let [cite   (re-pattern claim/bracket-cite)
        named  (update-vals (group-by :entity/name statements) #(mapv :entity/id %))]
    (vec (sort-by :claim
                  (for [s statements
                        :let [names (map #(subs % 1 (dec (count %))) (re-seq cite (or (:entity/doc s) "")))
                              ids   (into (sorted-set) (comp (mapcat named) (remove #{(:entity/id s)})) names)]
                        :when (seq ids)]
                    {:claim (:entity/id s) :cites (vec ids)})))))

;; ── the rules a computed claim is answered by ─────────────────────────────────

(defn- names-in
  "Every relation `form` could name: its symbols and keywords by short name, a closure (`r+`) as the
   relation it closes."
  [form]
  (into #{} (comp (filter #(or (symbol? %) (keyword? %)))
                  (map #(str/replace (name %) #"(?<=.)\+$" "")))
        (tree-seq coll? seq form)))

(defn- rules-answering
  "`{claim-eid #{eid}}` — for each computed claim of `computed`, the relations its answer rests on:
   every rule feeding `fabric-computed-holds` or `fabric-computed-fails` that answers it now, and
   every relation those are stated over, at any depth — a relation's own definition, and whatever
   feeds it. A claim no rule answers has no row.

   A computed claim can carry a judge's verdict too, and that verdict read what the rules check: one
   traced at the claim's elements alone would outlive the rule it was about."
  [db computed]
  (if (empty? computed)
    {}
    (let [rel   (fn [attr] (into {} (q db [:find '?n '?v :in '$ '% :where '[?r :structure/of :fukan.canvas.core.reflect/Relation]
                                           '[?r :entity/id ?i] '[(clojure.string/starts-with? ?i "relation:")]
                                           '[?r :entity/name ?n] ['?r attr '?v]])))
          eids  (into {} (q db '[:find ?n ?r :in $ % :where [?r :entity/id ?i]
                                 [(clojure.string/starts-with? ?i "relation:")] [?r :entity/name ?n]]))
          rule  (update-vals (rel :val/rule) edn/read-string)
          expr  (update-vals (rel :val/expr) edn/read-string)
          incl  (rel :val/incl)
          ;; what feeds an open head: an inclusion into it, stated bare or as a rule of its own
          feeds (grouped (for [[n e] expr :when (and (keyword? e) (or (rule n) (= ":sub" (incl n))))]
                           [(name e) n]))
          over  (memoize (fn [n]
                           (into (or (feeds n) #{})
                                 (filter eids)
                                 (cond (rule n)            (names-in (:bodies (rule n)))
                                       (= ":sub" (incl n)) nil
                                       :else               (names-in (expr n))))))
          rests (memoize (fn [n]
                           (loop [seen #{n} todo [n]]
                             (if-let [r (peek todo)]
                               (let [nxt (remove seen (over r))]
                                 (recur (into seen nxt) (into (pop todo) nxt)))
                               (into #{} (map eids) seen)))))]
      (reduce (fn [m [c n]] (update m c (fnil into #{}) (rests n)))
              {}
              (for [head  ["fabric-computed-holds" "fabric-computed-fails"]
                    n     (sort (feeds head)) :when (rule n)
                    [c]   (q db (conj '[:find ?c :in $ % :where] (list (symbol n) '?c '?c)))
                    :when (computed c)]
                [c n])))))

(defn- footprints
  "`{claim-eid #{eid}}` — what a judgement of each claim must trace: the elements it reads and the
   ones they contain, the code realizing any of them (a namespace standing for its public
   functions), and every private function those reach, transitively: by calling it, by naming it
   where no function does (`uses` — a namespace's values and what it registers when loaded, or a
   value the function reads), or, for a multimethod, through the methods its own namespace writes for it. Public callees are
   not followed: each is the realization of an element of its own, traced by the claims that read it.

   A claim may read code itself, with no element between — an instance a generic makes for each of
   some namespaces. A namespace read so stands for EVERY function it holds, private ones nothing
   names included: the claim is about that code, not about what an element shows of it. No other
   node moves when a function's body does (a namespace's digest leaves bodies to its functions).

   The claim itself is not included; an instance's generic is, since rewording the generic is
   rewording every instance. So are the rules answering a computed claim (`rules-answering`): a
   rule changed is another check, and a verdict given of the old one says nothing of it.

   What an element contains is read from the claim's perspectives (`persp`, `{claim-eid #{perspective}}`):
   a part is traced unless it stands alone from every perspective — declared a boundary from each
   of the claim's, or from all — since a claim held from several is judged from each of them."
  [db claims persp computed]
  (let [answers  (rules-answering db computed)
        reads    (grouped (q db '[:find ?c ?e :in $ % :where (is ?c :fukan.fabric.claim/Claim) (reads ?c ?x)
                                  (fabric-resolves ?x ?e)]))
        kids     (grouped (q db '[:find ?e ?k :in $ % :where (contains ?e ?k) (not [?k :val/plane "code"])]))
        bound    (set (map first (q db '[:find ?k :in $ % :where (fabric-boundary ?k ?k)])))
        bound-from (grouped (q db '[:find ?p ?k :in $ % :where (fabric-boundary-from ?k ?p)]))
        alone?   (fn [c k] (or (bound k)
                               (let [ps (persp c)]
                                 (and (seq ps) (every? #(contains? (bound-from % #{}) k) ps)))))
        parts    (fn [c e] (remove #(alone? c %) (kids e)))
        ;; an instance is judged against its generic's statement as much as its element's code
        generic-of (into {} (q db '[:find ?c ?g :in $ % :where (fabric-instance-of ?c ?g)]))
        realized (grouped (q db '[:find ?e ?k :in $ % :where (fabric-realizes-link ?k ?e) [?k :val/plane "code"]]))
        public   (grouped (q db '[:find ?n ?f :in $ % :where (contains ?n ?f) [?f :val/private false] (is ?f :fukan.common.extraction.clojure.operation/Fn)]))
        private? (set (map first (q db '[:find ?f :in $ % :where [?f :val/private true] (is ?f :fukan.common.extraction.clojure.operation/Fn)])))
        code?    (set (map first (q db '[:find ?k :in $ % :where [?k :val/plane "code"]])))
        functions (grouped (q db '[:find ?n ?f :in $ % :where (contains ?n ?f) [?n :val/plane "code"] [?f :val/private ?p] (is ?f :fukan.common.extraction.clojure.operation/Fn)]))
        out      (fn [kind] (cq/q '[:find ?f ?g :in $ ?k :where [?r :rel/from ?f] [?r :rel/kind ?k] [?r :rel/to ?g]] db kind))
        ;; a method is its multimethod's body when one namespace holds both; another namespace's
        ;; method is that namespace's own form, and a claim reading it reaches it there
        methods  (q db '[:find ?f ?g :in $ % :where [?s :rel/kind "fulfils"] [?s :rel/from ?m] [?s :rel/to ?f]
                         (contains ?n ?m) (contains ?n ?f)
                         [?r :rel/from ?m] [?r :rel/kind "calls"] [?r :rel/to ?g]])
        reaches  (grouped (concat (out "calls") (out "uses") methods))
        expand   (fn [k] (if-let [fs (public k)] (conj fs k) #{k}))
        close    (fn [fs] (loop [seen (set fs) todo (vec fs)]
                            (if-let [f (peek todo)]
                              (let [nxt (remove seen (filter private? (reaches f)))]
                                (recur (into seen nxt) (into (pop todo) nxt)))
                              seen)))]
    (into {} (for [c claims
                   :let [els  (into #{} (mapcat #(cons % (parts c %))) (reads c))
                         code (-> (into #{} (mapcat expand) (mapcat realized els))
                                  (into (mapcat #(cons % (functions %))) (filter code? els)))]]
               [c (cond-> (into els (close code))
                    (generic-of c) (conj (generic-of c))
                    (answers c)    (into (answers c)))]))))

(defn ^{:malli/schema [:=> [:cat :any] [:map-of :string :string]]}
  digests
  "`{identity digest}` of every node a ledger can name: every node not on the code plane — the
   declared design, the domain, the facts, the ledger's own records, and the reflected grammar —
   and the code nodes a claim reads.
   What a harness writes into a trace or an acceptance, read at the revision it builds."
  [db]
  (into {}
        (concat (q db '[:find ?i ?d :in $ % :where [?n :entity/id ?i] [?n :digest/self ?d]
                        (not [?n :val/plane "code"])])
                (q db '[:find ?i ?d :in $ % :where (is ?c :fukan.fabric.claim/Claim) (fabric-claim-reads ?c ?n)
                        [?n :entity/id ?i] [?n :digest/self ?d]]))))

(defn ^{:malli/schema [:=> [:cat :any] [:map-of :string :string]]}
  digests-with-doc
  "`{identity digest}` of each node `digests` names whose digest WITH its docstring differs from its
   own — the digest a record traced before docstrings left digests names, which the fabric reads as
   current as the node's own (`fabric-digest-current`). Only those nodes, so the answer stays
   small: a node absent here is current at its `digests` value alone. Beside them, for a function
   whose source digest took in more of its source, the digest it had before (`digest-before`),
   which is as current: no node has both, since a function carries no docstring here."
  [db]
  (into {}
        (concat (q db '[:find ?i ?d :in $ % :where [?n :digest/with-doc ?d] [?n :entity/id ?i]
                        (not [?n :val/plane "code"])])
                (q db '[:find ?i ?d :in $ % :where (is ?c :fukan.fabric.claim/Claim) (fabric-claim-reads ?c ?n)
                        [?n :digest/with-doc ?d] [?n :entity/id ?i]]))))

(defn- reading
  "`report`'s answer, read with the calculus held."
  [db {:keys [code?]}]
  (let [claims   (set (map first (q db '[:find ?c :in $ % :where (is ?c :fukan.fabric.claim/Claim)])))
        level    (into {} (q db '[:find ?x ?ln :in $ % :where (fabric-claim-owner ?x ?o) (fabric-level-of ?o ?l)
                                  [?l :entity/name ?ln]]))
        live     (one db 'live)       due (one db 'due)       moot (one db 'moot)
        root     (one db 'rootcause)  compound (one db 'compound)
        root-ob  (two db 'rootcause-ob)
        holds    (one db 'holds)
        failed   (into (set (map first (q db '[:find ?x :in $ % :where (fabric-latest ?s "truth" ?e)
                                                [?e :val/verdict "fails"] (is ?e :fukan.fabric.ledger/Evidence) (identity ?x ?s)])))
                       (map first (q db '[:find ?x :in $ % :where (fabric-computed-fails ?x ?x)])))
        rebut    (grouped (q db '[:find ?x ?ri :in $ % :where (fabric-open ?r) (is ?r :fukan.fabric.ledger/Rebuttal) [?r :val/against "truth"]
                                  [?r :val/aim ?i] (identity ?x ?i) (identity ?r ?ri)]))
        waits    (q db '[:find ?x ?ji ?pi :in $ % :where (target ?j ?x) (is ?j :fukan.fabric.justification/Justification)
                         (fabric-holds ?j) (not (fabric-rebutted ?j)) (fabric-premise ?j ?i ?p) (not (fabric-met ?p))
                         (identity ?j ?ji) (identity ?p ?pi)])
        waiting  (reduce (fn [m [x j p]] (update-in m [x j] (fnil conj #{}) p)) {} waits)
        unanswered (one db 'computed-unanswered)
        serves   (q db '[:find ?g ?l ?c :in $ % :where (fabric-serves-obligation ?g ?l ?c)])
        persp    (grouped (q db '[:find ?c ?p :in $ % :where (is ?c :fukan.fabric.claim/Claim) (fabric-perspective-of ?c ?p)]))
        computed (set (map first (q db '[:find ?c :in $ % :where (is ?c :fukan.fabric.claim/Claim) [?c :val/source "computed"]])))
        prints   (when code? (footprints db claims persp computed))
        ;; what a code reading says of code — its footprints, what each piece realizes, their
        ;; digests — wants only ids and digests, of ten thousand nodes on nido's own model: two
        ;; queries for all of them, not three a node (`ent`)
        id-of    (if code? (into {} (q db '[:find ?n ?i :in $ % :where [?n :entity/id ?i]])) {})
        digest-of (if code? (into {} (q db '[:find ?n ?d :in $ % :where [?n :digest/self ?d]])) {})
        before-of (if code? (into {} (q db '[:find ?n ?d :in $ % :where [?n :digest/before ?d]])) {})
        instance-of (into {} (q db '[:find ?c ?g :in $ % :where (fabric-instance-of ?c ?g)]))
        generics (q db '[:find ?g ?h :in $ % :where (fabric-generic-holder ?g ?h)])
        generic-formed (set (map first (q db '[:find ?g :in $ % :where (is ?g :fukan.fabric.generic/Generic)
                                                (identity ?g ?s) (fabric-latest ?s "form" ?e)])))
        generic-compound (set (map first (q db '[:find ?g :in $ % :where (is ?g :fukan.fabric.generic/Generic)
                                                  (identity ?g ?s) (fabric-latest ?s "form" ?e)
                                                  [?e :val/verdict "fails"] (is ?e :fukan.fabric.ledger/Evidence)])))
        code-node? (if code? (set (map first (q db '[:find ?n :in $ % :where [?n :val/plane "code"]]))) #{})
        holds-of (one db 'holds)
        justs    (q db '[:find ?j ?t :in $ % :where (is ?j :fukan.fabric.justification/Justification) (target ?j ?t)])
        premises (grouped (q db '[:find ?j ?p :in $ % :where (fabric-premise ?j ?i ?p)]))
        ;; the obligation each argument's target names, for every argument at once
        named-ob (into {} (for [[o l c] (q db '[:find ?o ?l ?c :in $ % :where
                                                 (is ?j :fukan.fabric.justification/Justification) (target ?j ?o)
                                                 (fabric-names-obligation ?o ?l ?c)])]
                            [o [l c]]))
        obs      (into {} (for [[rel status] [['live-ob :live] ['due-ob :due] ['moot-ob :moot]]]
                            [status (two db rel)]))
        unit-of  {:activated (one db 'activated) :exposed (one db 'exposed) :reoriented (one db 'reoriented)}
        ;; the statement types: asked once, and the readings only they answer asked only when the
        ;; model holds a typed claim — a model of bare claims reads as it did before the types
        species  (into {} (for [[c t] (q db '[:find ?c ?t :in $ % :where (fabric-typed-claim ?c)
                                                [?c :structure/of ?t]])]
                            ;; the sort's tag, stored as its string: `:fukan.fabric.claim/Rely` → `:rely`
                            [c (keyword (str/lower-case (peek (str/split (str t) #"/"))))]))
        typed?   (seq species)
        world    (into #{} (keep (fn [[c sp]] (when (= :assumption sp) c))) species)
        broken   (if (seq world) (one db 'broken) #{})
        decided  (q db '[:find ?d ?q :in $ % :where (is ?d :fukan.fabric.decision/Decision)
                         [?d :val/question ?q]])
        flagged  (cond-> {:unassigned (one db 'unassigned) :irrelevant (one db 'irrelevant)
                          :orphans (one db 'orphan) :unaccounted (one db 'unaccounted)
                          :unallocated #{} :accepted-relies #{} :unfit-requirements #{} :retired #{}}
                   typed?       (assoc :unallocated (one db 'unallocated)
                                       :accepted-relies (one db 'accepted-rely)
                                       :unfit-requirements (one db 'unfit))
                   (seq decided) (assoc :retired (one db 'retired)))
        superseded (if (seq decided) (one db 'superseded) #{})
        decision-due (if (seq decided) (one db 'decision-due) #{})
        revisit  (if (seq decided) (grouped (two db 'decision-revisit)) {})
        ;; every entity a row names is read whole, all of them together: the reading's queries do
        ;; not grow with the claims, arguments, obligations or units it holds
        known    (cq/entities db (distinct (concat claims (map first justs) (map second justs)
                                                   (mapcat val premises) (mapcat val persp)
                                                   (mapcat rest serves) (mapcat val named-ob)
                                                   (mapcat #(apply concat (val %)) obs)
                                                   (mapcat val unit-of) (mapcat val flagged)
                                                   compound unanswered (map first decided)
                                                   (mapcat val revisit)
                                                   (vals instance-of) (mapcat identity generics))))
        ent      (memoize (fn [e] (or (get known e) (cq/entity db e))))
        ident    (fn [e] {:id (:entity/id (ent e)) :name (:entity/name (ent e))})
        serving  (grouped (for [[g l c] serves]
                            [g (ledger/obligation-id (:entity/id (ent l)) (:entity/id (ent c)))]))
        target-id (fn [t] (if-let [[l c] (named-ob t)]
                            (ledger/obligation-id (:entity/id (ent l)) (:entity/id (ent c)))
                            (:entity/id (ent t))))
        assumption (one db 'assumption)
        unread   (if code?
                   #{}
                   (set (map first (q db '[:find ?c :in $ % :where (is ?c :fukan.fabric.claim/Claim)
                                           (reads ?c ?x) (fabric-unresolved ?x)]))))
        ;; the arguments for each claim whose own verdict does not stand — unjudged, failed or
        ;; rebutted — read off `justs`, never a query per node. A world assumption is met by
        ;; acceptance alone, so no argument is one to judge for it.
        argued   (grouped (for [[j t] justs :when (or (rebut j) (failed j) (not (holds-of j)))] [t j]))
        unmet-args (fn [x] (when-let [js (and (not (world x)) (argued x))]
                             {:because :argument-not-met
                              :justifications (vec (sort (map (comp :id ident) js)))}))
        why      (fn [x]
                   (let [w (cond-> []
                             (compound x)   (conj {:because :compound})
                             (broken x)     (conj {:because :broken})
                             (and (failed x) (not (world x))) (conj {:because :failed})
                             (rebut x)      (conj {:because :rebutted :by (vec (sort (rebut x)))})
                             (waiting x)    (into (for [[j ps] (waiting x)]
                                                    {:because :premise-not-met :justification j
                                                     :premises (vec (sort ps))}))
                             (unanswered x) (conj {:because :unanswered}))]
                     (cond
                       (seq w)             w
                       ;; an argument for it was made but does not stand: judge it, rather than
                       ;; ask a person to accept what an argument is meant to establish
                       (assumption x)      (if-let [a (unmet-args x)] [a] [{:because :unaccepted}])
                       (not (holds x))     (cond-> [{:because :no-valid-evidence}]
                                             (unmet-args x) (conj (unmet-args x)))
                       :else               [])))
        claim-row (fn [x status]
                    (cond-> (merge (ident x) {:kind :claim :species (species x :claim) :status status
                                              :doc (:entity/doc (ent x))})
                      (assumption x)  (assoc :assumption true)
                      (computed x)    (assoc :computed true)
                      (level x)       (assoc :level (level x))
                      (persp x)       (assoc :perspectives (vec (sort (map (comp :id ident) (persp x)))))
                      (serving x)     (assoc :serves (vec (sort (serving x))))
                      (seq (get prints x)) (assoc :footprint (vec (sort (keep id-of (get prints x)))))
                      (instance-of x) (assoc :instance-of (:id (ident (instance-of x))))
                      ;; whether a judgement of it would read code at all: an element not built yet
                      ;; is simply due, and is no judge's to rule on until its code exists
                      code?           (assoc :realized (boolean (some code-node? (get prints x))))
                      (= :due status) (assoc :root-cause (contains? root x) :why (why x))))
        nodes    (concat
                  (for [x live :when (claims x)] (claim-row x :live))
                  (for [x due :when (claims x)] (claim-row x (if (unread x) :unread :due)))
                  (for [x moot :when (claims x)] (claim-row x :moot))
                  (for [[status pairs] obs, [l c] pairs]
                    (cond-> {:node (ledger/obligation-id (:id (ident l)) (:id (ident c)))
                             :kind :obligation :link (:name (ident l)) :claim (:name (ident c))
                             :status status}
                      (= :due status) (assoc :root-cause (contains? root-ob [l c]))))
                  ;; every argument the model holds: what it argues for, from which premises, and
                  ;; whether it stands — so a harness can ask about an argument as about a claim
                  (for [[j t] justs]
                    (cond-> (merge (ident j) {:kind :justification :doc (:entity/doc (ent j))
                                              :target (target-id t)
                                              :premises (vec (sort (keep #(:entity/id (ent %)) (premises j))))
                                              :status (cond (rebut j) :rebutted (holds-of j) :holds :else :unjudged)})
                      (rebut j) (assoc :rebutted-by (vec (sort (rebut j))))
                      ;; its own latest valid truth verdict fails: refuted, not only challenged — a
                      ;; `:rebutted` row says an open rebuttal aims at it, whatever the evidence says
                      (failed j) (assoc :failed true)
                      (serving j) (assoc :serves (vec (sort (serving j)))))))
        units    (let [{a :activated e :exposed r :reoriented} unit-of]
                   (for [u (sort-by (comp str :id ident) (distinct (concat a e r)))
                         :let [row (cond-> (assoc (ident u) :unit (:id (ident u)))
                                     (a u) (assoc :activated true)
                                     (e u) (assoc :exposed true)
                                     (r u) (assoc :reoriented true))]]
                     (dissoc row :id)))
        named    (fn [xs] (vec (sort (map (comp :id ident) xs))))
        formed   (one db 'formed)
        ;; an instance's form is its generic's, so it is asked once, of the generic
        unformed (concat
                  (for [c claims :when (and (not (formed c)) (not (instance-of c)))
                        :let [signs (form-signs (:entity/doc (ent c)))]]
                    (cond-> {:claim (:id (ident c))} (seq signs) (assoc :signs signs)))
                  (for [[g _] generics :when (not (generic-formed g))
                        :let [signs (form-signs (:entity/doc (ent g)))]]
                    (cond-> {:claim (:id (ident g)) :generic true} (seq signs) (assoc :signs signs))))
        per-generic (frequencies (vals instance-of))
        ;; an instance that LEFT its role while holding: its records are orphans now, and the newest
        ;; truth verdict on it held — the description stopped choosing an element because it was
        ;; fixed, which a stable description never does. Or the element itself left: `:element`
        ;; says whether the model still holds it, for any kind of element. `:absent` is no more
        ;; than that — deleted, renamed, or outside the code this reading was given, which only
        ;; whoever chose the code can tell apart; so the row stands and says it, never goes missing
        ;; from a reading of part of the code. Read without code, nothing absent can be told of:
        ;; `:unread`
        gids     (set (for [[g _] generics] (:id (ident g))))
        held-ids (memoize (fn [i] (boolean (seq (q db '[:find ?n :in $ % ?i :where [?n :entity/id ?i]] i)))))
        unbound  (vec (sort-by :instance
                               (for [[s es] (group-by :val/subject
                                                      (filter #(and (= "truth" (:val/aspect %)) (:val/subject %))
                                                              (vals (cq/entities db (vec (:orphans flagged))))))
                                     :let [newest (last (sort-by (juxt :val/at :entity/id) es))
                                           [gid el] (str/split (str s) #"@" 2)]
                                     :when (and (= "holds" (:val/verdict newest)) (str/includes? (str s) "@")
                                                (gids gid))]
                                 {:instance s :generic gid :held-at (:val/at newest)
                                  :element (cond (held-ids el) :present code? :absent :else :unread)})))
        flags    {:unassigned          (named (:unassigned flagged))
                  :compound            (vec (for [c (sort-by (comp :id ident) compound)]
                                              {:claim (:id (ident c))
                                               :signs (form-signs (:entity/doc (ent c)))}))
                  :unformed            (vec (sort-by :claim unformed))
                  :irrelevant          (named (:irrelevant flagged))
                  :orphans             (named (:orphans flagged))
                  :computed-unanswered (named unanswered)
                  ;; a public function the design names no operation for, in a namespace it itemizes
                  :unaccounted         (named (:unaccounted flagged))
                  :unread              (named (filter claims unread))
                  ;; an instance no longer produced whose newest truth verdict held: it left its role
                  ;; because it was fixed — an unstable description (`fukan.fabric.role`) — or its
                  ;; element is no longer in the model (`:element`)
                  :unbound             unbound
                  ;; a Produced mention nothing answers to — a facts file naming a renamed element,
                  ;; say — which would otherwise only be silent
                  :unresolved          (vec (sort (distinct (map first (q db '[:find ?i :in $ % :where
                                                                              (fabric-unresolved ?x) (is ?x :fukan.fabric.produced/Produced) [?x :val/id ?i]])))))
                  ;; a wanted requirement nothing below answers for: neither refined nor passed down
                  :unallocated         (named (:unallocated flagged))
                  ;; a rely met only by acceptance — a rely should be discharged
                  :accepted-relies     (named (:accepted-relies flagged))
                  ;; a claim naming another in its own text: a premise no argument states, so its
                  ;; verdict rests on what nothing propagates — make it an argument
                  :cited-premises      (cited-premises (map ent (concat (remove instance-of claims) (map first generics))))
                  ;; what only superseded decisions introduced: remove it, or rehome it
                  :retired             (named (:retired flagged))
                  ;; a requirement stating no fit is not ready to accept
                  :unfit-requirements  (named (:unfit-requirements flagged))}
        nodes    (vec (sort-by (juxt (comp str :status) (comp str :node) :id) nodes))]
    {:nodes  (mapv #(-> % (assoc :node (or (:node %) (:id %))) (dissoc :id)) nodes)
     :units  (vec units)
     ;; every decision: whether it stands, whether something it introduced is due, and the world
     ;; assumptions it bets on that are not met
     :decisions (vec (sort-by :decision
                              (for [[d qn] decided]
                                {:decision (:id (ident d)) :question qn
                                 :status   (if (superseded d) :superseded :standing)
                                 :due      (contains? decision-due d)
                                 :revisit  (vec (sort (map (comp :id ident) (revisit d))))})))
     ;; every generic: what holds it, how many instances its selection made, its form and
     ;; whether its instances are computed or judged
     :generics (vec (sort-by :generic
                             (for [[g h] generics]
                               (cond-> {:generic (:id (ident g)) :holder (:id (ident h))
                                        :doc (:entity/doc (ent g)) :instances (get per-generic g 0)
                                        ;; computed (a rule answers each instance) or judged
                                        :source (:val/source (ent g))}
                                 (generic-formed g)   (assoc :formed true)
                                 (generic-compound g) (assoc :compound true)))))
     ;; every role with a description: how many players it has, and how many of them its
     ;; description found (`fukan.fabric.role`)
     :roles  (vec (for [[r rid] (sort-by second (q db '[:find ?r ?rid :in $ % :where
                                                        [?r :structure/of :fukan.common.vocab.role/Role]
                                                        [?r :val/derive ?d] [?r :entity/id ?rid]]))]
                    {:role    rid
                     :players (count (q db '[:find ?x :in $ % ?r :where (plays ?r ?x)] r))
                     :found   (count (q db '[:find ?p :in $ % ?r :where
                                             (is ?p :fukan.fabric.role/Plays) (of-role ?p ?r)] r))}))
     :flags  flags
     :counts (merge (frequencies (map :status nodes))
                    {:units (count units)}
                    (into {} (for [[k v] flags] [k (count v)])))
     :code?  (boolean code?)
     ;; which design elements each piece of code read realizes — how a reader tells the part of
     ;; the code a design already covers from the part it does not
     :realized (if code?
                 (into (sorted-map)
                       (for [[k es] (grouped (q db '[:find ?k ?e :in $ % :where (fabric-realizes-link ?k ?e)
                                                    [?k :val/plane "code"]]))]
                         [(id-of k) (vec (sort (keep id-of es)))]))
                 {})
     :digests (merge (digests db)
                     ;; the code a footprint holds, so a harness can trace it at this revision
                     (into {} (for [x (distinct (mapcat val prints)) :let [d (digest-of x)] :when d]
                                [(id-of x) d])))
     ;; a trace at one of these is as current as one at `:digests`: what a harness comparing a
     ;; record's trace with this reading reads beside it
     :digests-with-doc (merge (digests-with-doc db)
                              (into {} (for [x (distinct (mapcat val prints)) :let [d (before-of x)] :when d]
                                         [(id-of x) d])))}))

;; ── what a change puts at stake (doc/STACK.md §8) ───────────────────────────
;; Changed element → claims at stake → the arguments resting on them → what those arguments serve →
;; the decisions behind it. Reasoning only (STACK.md §2): it reads declarations — reads, owners,
;; containment, realization, premises, targets, obligations, decisions — and names no package's
;; vocabulary. The changed set is bound by rules built for the one question, from literal ids, so
;; every rule below is led by what the change touched and nothing is stored.

(def ^:private stake-rules
  "The rules of the at-stake reading, beside the ones `changed-rules` makes. Each is led by the
   change, so what it derives is no larger than what the change reaches.

   TOUCHED — what the change is a change OF: each changed element; and, for changed code, the
   design element it realizes. Code is lifted to its design because claims read the design and
   reach code only through realization (`footprints`): a changed function touches the element it
   realizes, a changed function in a namespace that realizes an element touches that element, and a
   changed PRIVATE function touches what its callers do, and what else names it
   (`uses`) — the footprint's walk into private functions, run backward, a multimethod's methods with it. Only code is lifted. A design element realizing an element above does not
   touch it: a change to how a thing is built is not a change to what it is for. What the change
   means above is reached through the obligations and arguments below, never by realization.

   AT STAKE — a claim whose FOOTPRINT the change reaches: it reads a touched element, or an element
   whose interior holds one (a claim about a module is at stake when an operation in it changes);
   or it reads code the change reaches, itself or the namespace holding it;
   or its owner is touched; or it, or the generic it is an instance of, is itself changed. The
   interior is containment followed upward from the touched element, stopping where a part is
   declared to stand alone (`fabric-boundary`) — the interior L9 reads. A boundary declared from a
   perspective does not stop it: that part is inside its container from every other perspective,
   so a claim about the container may still read it, and selecting too much is the safe side.
   Containment is never followed upward to TOUCH the container: an owner of a whole is not at
   stake because a part of the whole changed, or every change would put the root's claims at stake.

   An OBLIGATION is at stake when its owner (the link's lower element) or its link is touched, or
   the claim it passes down is at stake.

   RESTING — an argument (a justification) is at stake when a premise rests on the change or it is
   itself changed; its target then rests on the change too, and the arguments that target is a
   premise of, upward. A target that is an obligation rests, and so does the claim it passes down:
   that is how a fulfilment below reaches the requirement above, and refinement then reaches the
   requirements it narrows. Arguments FOR a claim at stake are not followed: their premises did
   not move."
  '[[(fabric-stake-code ?k) (fabric-stake-changed ?k) [?k :val/plane "code"]]
    [(fabric-stake-code ?f) (fabric-stake-code ?k) [?k :val/private true] (is ?k :fukan.common.extraction.clojure.operation/Fn) [?r :rel/to ?k]
     [?r :rel/kind "calls"] [?r :rel/from ?f]]
    [(fabric-stake-code ?f) (fabric-stake-code ?k) [?k :val/private true] (is ?k :fukan.common.extraction.clojure.operation/Fn) [?r :rel/to ?k]
     [?r :rel/kind "uses"] [?r :rel/from ?f]]
    ;; a method written beside its multimethod is that function's body
    [(fabric-stake-code ?f) (fabric-stake-code ?m) [?s :rel/from ?m] [?s :rel/kind "fulfils"]
     [?s :rel/to ?f] (contains ?n ?m) (contains ?n ?f)]

    [(fabric-stake-touched ?x) (fabric-stake-changed ?x)]
    [(fabric-stake-touched ?x) (fabric-stake-code ?k) (fabric-realizes-link ?k ?x)]
    [(fabric-stake-touched ?x) (fabric-stake-code ?k) (contains ?n ?k) (fabric-realizes-link ?n ?x)]

    [(fabric-stake-within ?x) (fabric-stake-touched ?x)]
    ;; code a claim reads itself: reached with no element in between
    [(fabric-stake-within ?k) (fabric-stake-code ?k)]
    [(fabric-stake-within ?w) (fabric-stake-within ?x) (contains ?w ?x) (not (fabric-boundary ?x ?x))]

    [(fabric-stake-claim ?c) (fabric-stake-within ?n) (fabric-claim-reads ?c ?n)]
    [(fabric-stake-claim ?c) (fabric-stake-touched ?u) (fabric-claim-owner ?c ?u)]
    [(fabric-stake-claim ?c) (fabric-stake-touched ?c) (is ?c :fukan.fabric.claim/Claim)]
    [(fabric-stake-claim ?c) (fabric-stake-touched ?g) (fabric-instance-of ?c ?g)]

    [(fabric-stake-ob ?l ?c) (fabric-stake-touched ?u) (fabric-obligation-owner ?l ?c ?u)]
    [(fabric-stake-ob ?l ?c) (fabric-stake-touched ?l) (fabric-obligation ?l ?c)]
    [(fabric-stake-ob ?l ?c) (fabric-stake-claim ?c) (fabric-obligation ?l ?c)]

    [(fabric-stake-argument ?j) (fabric-stake-rests ?p) (fabric-premise ?j ?i ?p)]
    [(fabric-stake-argument ?j) (fabric-stake-touched ?j) (is ?j :fukan.fabric.justification/Justification)]

    [(fabric-stake-rests-ob ?l ?c) (fabric-stake-ob ?l ?c)]
    [(fabric-stake-rests-ob ?l ?c) (fabric-stake-argument ?j) (target ?j ?o) (fabric-names-obligation ?o ?l ?c)]

    [(fabric-stake-rests ?c) (fabric-stake-claim ?c)]
    [(fabric-stake-rests ?t) (fabric-stake-argument ?j) (target ?j ?t) (is ?t :fukan.fabric.claim/Claim)]
    [(fabric-stake-rests ?c) (fabric-stake-rests-ob ?l ?c)]

    [(fabric-stake-decision ?d) (fabric-stake-touched ?x) (fabric-introduced ?d ?x)]
    [(fabric-stake-decision ?d) (fabric-stake-claim ?x) (fabric-introduced ?d ?x)]])

(defn- changed-rules
  "The rule naming the changed set: one body per id, each a literal, so the reading's every rule is
   led by a constant. An empty set is a rule deriving nothing."
  [changed]
  (if (seq changed)
    (for [i changed] [(list 'fabric-stake-changed '?x) ['?x :entity/id i]])
    '[[(fabric-stake-changed ?x) [?x :fabric/never-changed true]]]))

(defn- at-stake*
  "`:at-stake`'s answer for the ids `changed`, read with the calculus held."
  [db changed]
  (let [rules  (vec (concat (changed-rules changed) stake-rules))
        ask    (fn [query] (cq/q query db rules))
        ones   (fn [rel] (set (map first (ask (vec (concat '[:find ?x :in $ % :where] [(list rel '?x)]))))))
        known  (set (map first (ask '[:find ?i :in $ % :where (fabric-stake-changed ?x) [?x :entity/id ?i]])))
        touched (ones 'fabric-stake-touched)
        claims (ones 'fabric-stake-claim)
        rests  (ones 'fabric-stake-rests)
        args   (ones 'fabric-stake-argument)
        decs   (ones 'fabric-stake-decision)
        obs    (ask '[:find ?l ?c :in $ % :where (fabric-stake-rests-ob ?l ?c)])
        species (into {} (for [[c t] (ask '[:find ?c ?t :in $ % :where (fabric-stake-rests ?c) (fabric-typed-claim ?c)
                                             [?c :structure/of ?t]])]
                           [c (keyword (str/lower-case (peek (str/split (str t) #"/"))))]))
        inst   (into {} (ask '[:find ?c ?g :in $ % :where (fabric-stake-rests ?c) (fabric-instance-of ?c ?g)]))
        ent    (cq/entities db (distinct (concat touched rests args decs (vals inst) (mapcat identity obs))))
        id     (fn [e] (:entity/id (or (get ent e) (cq/entity db e))))
        ids    (fn [xs] (vec (sort (map id xs))))
        row    (fn [c] (cond-> {:claim (id c) :species (species c :claim)}
                         (inst c) (assoc :instance-of (id (inst c)))))
        rows   (fn [cs] (vec (sort-by :claim (map row cs))))]
    {:changed     (vec (sort changed))
     ;; an id the model holds nothing by: misspelt, or code read without `--src`
     :unknown     (vec (sort (remove known changed)))
     :touched     (ids touched)
     :claims      (rows claims)
     :generics    (vec (sort (distinct (keep :instance-of (rows claims)))))
     :arguments   (ids args)
     :obligations (vec (sort (for [[l c] obs] (ledger/obligation-id (id l) (id c)))))
     ;; what the arguments resting on the change end at, upward: claims not at stake themselves —
     ;; typically the requirements a fulfilment below answers, and those they refine
     :served      (rows (remove claims rests))
     :decisions   (ids decs)}))

(defn ^{:malli/schema [:=> [:cat :any [:sequential :string]] :map]}
  at-stake
  "What a change to the elements whose ids are `changed` puts at stake (doc/STACK.md §8):

     {:changed [id] :unknown [id]          ; as asked, and those the model holds nothing by
      :touched [id]                         ; the changed, and the design elements changed code realizes
      :claims [{:claim :species :instance-of}]   ; at stake: the change reaches the footprint or owner
      :generics [id]                        ; the generics of the instances at stake
      :arguments [id]                       ; justifications resting on the change, upward
      :obligations [link⊗claim]             ; obligations at stake or argued for by those
      :served [{:claim :species}]           ; what those arguments end at, not at stake itself
      :decisions [id]}                      ; decisions introducing a touched element or a claim at stake

   The rules — what touches, what puts a claim at stake, what rests — are `stake-rules`'. It reads
   only declarations, never a verdict, so it says what a change MAY affect, never that it did."
  [db changed]
  (db/timed :at-stake #(cq/with-held db strata (fn [] (at-stake* db changed)))))

(defn- fabric-tier?
  "Whether the structure tagged `tag` is declared by the fabric tier — its namespace is
   `fukan.fabric` or one under it. The tier is selected by who declares a structure, never by any
   kind a canvas uses."
  [tag]
  (let [n (str (namespace tag))]
    (or (= "fukan.fabric" n) (str/starts-with? n "fukan.fabric."))))

(defn ^{:malli/schema [:=> [:cat :any] [:vector :map]]}
  laws
  "The fabric's laws over `db` — `:laws`' rows: each law of a structure the fabric tier declares
   that this model breaks, `{:structure :law :key :vars :offenders}`, its offender rows named as
   `check`'s findings name them (`law/offender-label`'s naming, read in one batch) and sorted by
   what is printed; and each one that could not be decided, `{:structure :law :key :undecided
   :reason}`. A law that held is no row. Sorted by structure, then law.

   Never throws: an undecided law is a row, and should deciding the tier fail as a whole, that is
   one row saying so — the reading answers either way."
  [db]
  (try
    (let [results (law/structural-where db fabric-tier?)
          ;; every offender eid named in one batch (`cq/entities`): a query per offender would grow
          ;; with the model
          ents    (cq/entities db (filter int? (mapcat #(mapcat identity (:offenders %)) results)))
          label   (fn [x] (if (int? x)
                            (let [e (get ents x)] (or (:entity/name e) (:entity/id e) (str x)))
                            (str x)))]
      (->> (for [r results
                :let [base (cond-> {:structure (:structure r) :law (:law r)} (:key r) (assoc :key (:key r)))]
                :when (some r [:offenders :unsupported :over-budget])]
            (cond
              (:over-budget r) (assoc base :undecided :over-budget
                                      :reason (str "outran the " law/*law-budget-ms* "ms per-law budget"))
              (:unsupported r) (assoc base :undecided (:stage r) :reason (:reason r))
              :else (assoc base
                           :vars (mapv str (:vars r))
                           :offenders (->> (:offenders r)
                                           (mapv #(mapv label %))
                                           (sort-by vec)
                                           vec))))
          (sort-by (juxt (comp str :structure) :law))
          vec))
    (catch Exception e
      [{:structure nil :law "the fabric tier's laws" :undecided :error
        :reason (or (ex-message e) (str (class e)))}])))

(defn ^{:malli/schema [:=> [:cat :any :map] :map]}
  report
  "The liveness answer for `db`. `opts` carries `:code?` — whether the model was built with code —
   and, when a change is asked about, `:changed`, the ids of the elements it changed: the answer
   then carries `:at-stake` (`at-stake`).
   `:digests-with-doc` is, for each such node whose digest with its docstring differs, that digest
   (`digests-with-doc`): a record traced at it is current too, so a harness that compares a trace
   with this reading itself accepts either.
   `:digests` is every nameable node's current digest (`digests`), so a harness writing a record
   from this reading traces what it read at this revision."
  [db {:keys [changed] :as opts}]
  (db/timed :reading #(cq/with-held db strata
                        (fn [] (let [broken (laws db)]
                                 (cond-> (-> (reading db opts)
                                             (assoc :laws broken)
                                             (update :counts assoc
                                                     :laws (count (remove :undecided broken))
                                                     :laws-undecided (count (filter :undecided broken))))
                                   changed (assoc :at-stake (at-stake* db changed))))))))

(defn ^{:malli/schema [:=> [:cat :map] :boolean]}
  quiet?
  "Nothing is due and no flag is raised — the verb's exit 0. `:laws` is a reading and moves
   nothing here."
  [{:keys [nodes flags]}]
  (and (not-any? #(#{:due :unread} (:status %)) nodes)
       (every? empty? (vals flags))))

(defn ^{:malli/schema [:=> [:cat :map] :string]}
  edn
  "The answer as EDN, one entry of the top-level map to a line and one element of each of its
   vectors to a line — what `--format edn` prints. Not `clojure.pprint`: a reading of nido's tree is
   twelve megabytes of EDN, which pprint took thirty seconds to lay out and this prints in a tenth
   of one. Reads back as the same data."
  [answer]
  (binding [*print-namespace-maps* false *print-length* nil *print-level* nil]
    (let [entry (fn [[k v]]
                  (if (and (vector? v) (seq v))
                    (str (pr-str k) "\n [" (str/join "\n  " (map pr-str v)) "]")
                    (str (pr-str k) " " (pr-str v))))]
      (str "{" (str/join "\n " (map entry answer)) "}\n"))))

(defn- stake-text
  "`:at-stake` as lines a person reads."
  [{:keys [changed unknown claims arguments obligations served decisions]}]
  (let [claim (fn [{:keys [claim species]}] (str claim " (" (name species) ")"))
        line  (fn [label xs] (when (seq xs) (str "    " label ": " (str/join ", " xs))))]
    (concat
     [(format "  at stake, for %d changed: %d claims, %d arguments, %d obligations, %d served, %d decisions"
              (count changed) (count claims) (count arguments) (count obligations) (count served)
              (count decisions))]
     (keep identity
           [(line "unknown" unknown)
            (line "claims" (map claim claims))
            (line "arguments" arguments)
            (line "obligations" obligations)
            (line "served" (map claim served))
            (line "decisions" decisions)]))))

(defn ^{:malli/schema [:=> [:cat :map] :string]}
  text
  "The answer as lines a person reads."
  [{:keys [nodes units decisions flags counts code? at-stake] broken :laws}]
  (str/join
   "\n"
   (concat
    [(format "%d live, %d due, %d moot%s — %d units"
             (get counts :live 0) (get counts :due 0) (get counts :moot 0)
             (if (pos? (get counts :unread 0)) (format ", %d unread (built without code)" (:unread counts)) "")
             (:units counts))]
    (for [n nodes :when (#{:due :unread} (:status n))]
      (str "  " (name (:status n)) (when (:root-cause n) " ROOT") "  " (:node n)
           (when (seq (:why n))
             (str "  — " (str/join "; " (for [w (:why n)]
                                         (case (:because w)
                                           :rebutted (str "rebutted by " (str/join ", " (:by w)))
                                           :premise-not-met (str "waiting on " (str/join ", " (:premises w))
                                                                 " (" (:justification w) ")")
                                           (name (:because w)))))))))
    (for [d decisions]
      (str "  decision " (:decision d) ": " (name (:status d))
           (when (:due d) " due")
           (when (seq (:revisit d)) (str " — revisit: bets on " (str/join ", " (:revisit d)) " not met"))))
    (for [u units]
      (str "  unit " (:unit u) ":"
           (when (:activated u) " activated") (when (:exposed u) " exposed")
           (when (:reoriented u) " reoriented")))
    (for [[k v] flags :when (seq v)]
      (format "  flag %s: %d" (name k) (count v)))
    (for [{:keys [structure law offenders undecided reason]} broken]
      (if undecided
        (str "  law undecided (" (name undecided) ") " structure " — " law (when reason (str ": " reason)))
        (str "  law broken " structure " — " law ": " (count offenders) " offending"
             (when (seq offenders)
               (str " (" (str/join ", " (map #(str/join " ⊗ " %) (take 3 offenders)))
                    (when (< 3 (count offenders)) ", …") ")")))))
    (when-not code? ["  (built without --src: claims about code have nothing to read)"])
    (when at-stake (stake-text at-stake)))))
