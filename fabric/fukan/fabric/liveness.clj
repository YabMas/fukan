(ns fukan.fabric.liveness
  "The LIVENESS reading — what `fukan.cli liveness` prints. A printer over the calculus, like
   `describe` is over the declaration: it decides nothing the calculus does not, and it is never a
   law.

   The answer, as data:

     {:nodes  [{:node :name :kind :level :status :root-cause :why} …]   ; every wanted or moot node
      :units  [{:unit :name :activated :exposed :reoriented} …]
      :flags  {:unassigned :compound :unformed :irrelevant :orphans :computed-unanswered :unread
               :unresolved}
      :counts {…}}

   `:status` is `:live`, `:due` or `:moot`. A due node says WHY: `:compound`, `:failed`,
   `:rebutted` (naming the rebuttals), `:premise-not-met` (naming the justification and the
   premises), `:no-valid-evidence`, `:unaccepted` (an assumption nothing justifies and no one
   accepted), `:unanswered` (a computed claim no rule answers). `:root-cause` says whether its
   failure is its own (§8.5).

   Built without code (no `--src`), a claim that reads a node of the code plane has nothing to read:
   it is reported `:unread` — never `:due` — and listed under that flag.

   The flags are READINGS in this phase, never laws: unassigned, compound and unformed claims, L10
   relevance, orphan ledger records. An unformed claim carries the MECHANICAL SIGNS a form judge
   would look at — several sentences, clauses joined by a conjunction — computed from its text,
   never a verdict."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [fukan.canvas.core.structure :as s]
            [fukan.canvas.ingestion.canvas-source :as canvas-source]
            [fukan.cozo.build :as cozo-build]
            [fukan.cozo.query :as cq]
            [fukan.model.extraction :as extraction]
            [fukan.fabric]
            [fukan.fabric.calculus :as calculus]
            [fukan.fabric.facts :as fabric-facts]
            [fukan.fabric.ledger :as ledger]))

;; ── building the model ───────────────────────────────────────────────────────

(defn ^{:malli/schema [:=> [:cat :map] :any]}
  build
  "The model the verb reads: the instance specs under `spec-dirs`, the code under `src` through the
   registered extractor when `src` is given and exists, the ledger `files` on the ledger plane, and
   each facts file of `facts` (`{plane [file …]}`) on the plane it names."
  [{:keys [spec-dirs src ledger facts]}]
  (binding [canvas-source/*spec-dirs* spec-dirs]
    (let [nss   (canvas-source/require-canvas-namespaces!)
          code  (if (and src (.exists (io/file src)))
                  (extraction/extract-facts src)
                  {:roots []})
          given (fabric-facts/planes facts)
          owned (into #{ledger/plane "code"} (keys (:planes code)))
          _     (when-let [p (some owned (keys given))]
                  (throw (ex-info (str "facts cannot be put on the " (pr-str p) " plane — its producer owns it")
                                  {:plane p})))
          facts (update code :planes merge given {ledger/plane (ledger/ledger-roots (ledger/read-ledger ledger))})]
      (cozo-build/model->cozo nss facts))))

;; ── reading the calculus ─────────────────────────────────────────────────────

(defn- q [db query & args]
  (apply cq/q query db (s/vocab-rules) args))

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

(defn ^{:malli/schema [:=> [:cat :any :map] :map]}
  report
  "The liveness answer for `db`. `opts` carries `:code?` — whether the model was built with code.
   `:digests` is every nameable node's current digest (`digests`), so a harness writing a record
   from this reading traces what it read at this revision."
  [db {:keys [code?]}]
  (let [ent      (memoize (fn [e] (cq/entity db e)))
        ident    (fn [e] {:id (:entity/id (ent e)) :name (:entity/name (ent e))})
        claims   (set (map first (q db '[:find ?c :in $ % :where (is ?c :fukan.fabric.claim/Claim)])))
        level    (into {} (q db '[:find ?x ?ln :in $ % :where (fabric-claim-owner ?x ?o) (fabric-level-of ?o ?l)
                                  [?l :entity/name ?ln]]))
        live     (one db 'live)       due (one db 'due)       moot (one db 'moot)
        root     (one db 'rootcause)  compound (one db 'compound)
        holds    (one db 'holds)
        failed   (into (set (map first (q db '[:find ?x :in $ % :where (fabric-latest ?s "truth" ?e)
                                                [?e :val/verdict "fails"] (identity ?x ?s)])))
                       (map first (q db '[:find ?x :in $ % :where (fabric-computed-fails ?x ?x)])))
        rebut    (grouped (q db '[:find ?x ?ri :in $ % :where (fabric-open ?r) [?r :val/against "truth"]
                                  [?r :val/aim ?i] (identity ?x ?i) (identity ?r ?ri)]))
        waits    (q db '[:find ?x ?ji ?pi :in $ % :where (target ?j ?x) (is ?j :fukan.fabric.justification/Justification)
                         (fabric-holds ?j) (not (fabric-rebutted ?j)) (fabric-premise ?j ?i ?p) (not (fabric-met ?p))
                         (identity ?j ?ji) (identity ?p ?pi)])
        waiting  (reduce (fn [m [x j p]] (update-in m [x j] (fnil conj #{}) p)) {} waits)
        unanswered (one db 'computed-unanswered)
        assumption (one db 'assumption)
        unread   (if code?
                   #{}
                   (set (map first (q db '[:find ?c :in $ % :where (is ?c :fukan.fabric.claim/Claim)
                                           (reads ?c ?x) (fabric-unresolved ?x)]))))
        why      (fn [x]
                   (let [w (cond-> []
                             (compound x)   (conj {:because :compound})
                             (failed x)     (conj {:because :failed})
                             (rebut x)      (conj {:because :rebutted :by (vec (sort (rebut x)))})
                             (waiting x)    (into (for [[j ps] (waiting x)]
                                                    {:because :premise-not-met :justification j
                                                     :premises (vec (sort ps))}))
                             (unanswered x) (conj {:because :unanswered}))]
                     (cond
                       (seq w)             w
                       (assumption x)      [{:because :unaccepted}]
                       (not (holds x))     [{:because :no-valid-evidence}]
                       :else               [])))
        claim-row (fn [x status]
                    (cond-> (merge (ident x) {:kind :claim :status status})
                      (level x)       (assoc :level (level x))
                      (= :due status) (assoc :root-cause (contains? root x) :why (why x))))
        nodes    (concat
                  (for [x live :when (claims x)] (claim-row x :live))
                  (for [x due :when (claims x)] (claim-row x (if (unread x) :unread :due)))
                  (for [x moot :when (claims x)] (claim-row x :moot))
                  (for [[rel status] [['live-ob :live] ['due-ob :due] ['moot-ob :moot]]
                        [l c] (two db rel)]
                    (cond-> {:node (ledger/obligation-id (:id (ident l)) (:id (ident c)))
                             :kind :obligation :link (:name (ident l)) :claim (:name (ident c))
                             :status status}
                      (= :due status) (assoc :root-cause (contains? (two db 'rootcause-ob) [l c])))))
        units    (let [a (one db 'activated) e (one db 'exposed) r (one db 'reoriented)]
                   (for [u (sort-by (comp str :id ident) (distinct (concat a e r)))
                         :let [row (cond-> (assoc (ident u) :unit (:id (ident u)))
                                     (a u) (assoc :activated true)
                                     (e u) (assoc :exposed true)
                                     (r u) (assoc :reoriented true))]]
                     (dissoc row :id)))
        named    (fn [xs] (vec (sort (map (comp :id ident) xs))))
        formed   (one db 'formed)
        unformed (for [c claims :when (not (formed c))
                       :let [signs (form-signs (:entity/doc (ent c)))]]
                   (cond-> {:claim (:id (ident c))} (seq signs) (assoc :signs signs)))
        flags    {:unassigned          (named (one db 'unassigned))
                  :compound            (vec (for [c (sort-by (comp :id ident) compound)]
                                              {:claim (:id (ident c))
                                               :signs (form-signs (:entity/doc (ent c)))}))
                  :unformed            (vec (sort-by :claim unformed))
                  :irrelevant          (named (one db 'irrelevant))
                  :orphans             (named (one db 'orphan))
                  :computed-unanswered (named unanswered)
                  :unread              (named (filter claims unread))
                  ;; a Produced mention nothing answers to — a facts file naming a renamed element,
                  ;; say — which would otherwise only be silent
                  :unresolved          (vec (sort (distinct (map first (q db '[:find ?i :in $ % :where
                                                                              (fabric-unresolved ?x) [?x :val/id ?i]])))))}
        nodes    (vec (sort-by (juxt (comp str :status) (comp str :node) :id) nodes))]
    {:nodes  (mapv #(-> % (assoc :node (or (:node %) (:id %))) (dissoc :id)) nodes)
     :units  (vec units)
     :flags  flags
     :counts (merge (frequencies (map :status nodes))
                    {:units (count units)}
                    (into {} (for [[k v] flags] [k (count v)])))
     :code?  (boolean code?)
     :digests (digests db)}))

(defn ^{:malli/schema [:=> [:cat :map] :boolean]}
  quiet?
  "Nothing is due and no flag is raised — the verb's exit 0."
  [{:keys [nodes flags]}]
  (and (not-any? #(#{:due :unread} (:status %)) nodes)
       (every? empty? (vals flags))))

(defn ^{:malli/schema [:=> [:cat :map] :string]}
  text
  "The answer as lines a person reads."
  [{:keys [nodes units flags counts code?]}]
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
    (for [u units]
      (str "  unit " (:unit u) ":"
           (when (:activated u) " activated") (when (:exposed u) " exposed")
           (when (:reoriented u) " reoriented")))
    (for [[k v] flags :when (seq v)]
      (format "  flag %s: %d" (name k) (count v)))
    (when-not code? ["  (built without --src: claims about code have nothing to read)"]))))
