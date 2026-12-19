(ns fukan.cozo.law
  "The law engine on Cozo — compile a defstructure law's datalog (offenders + where, plus the
   rules it reads at) → CozoScript via the general query compiler (`fukan.cozo.query`), run it, and
   return offenders. THIS is `check`: it evaluates the laws the kernel DEFINES (`structure/laws-of`).
   Evaluation lives here (the engine) rather than as a hollow shell in the kernel — the kernel owns
   definition, the engine owns evaluation, and the dependency runs one way (engine → kernel), so
   there is no cycle and no registry to break one.

   HYBRID: the auto-generated scalar TYPE-CHECK laws don't compile — they validate a leaf value
   through the malli dialect (`typing/value-valid?`), which has no CozoScript form. So
   `check-structural` runs them split: Cozo finds each instance's leaf value (in its typed bucket),
   Clojure runs the malli check. Everything else compiles to pure CozoScript.

   `check` is the fail-closed violation view; `check-structural` is the full per-law roll-call
   (including coverage/`:unsupported`). `violations-of`/`violation-names`/`violation-rows` are the readers
   over `check`."
  (:require [clojure.string :as str]
            [fukan.canvas.core.structure :as structure]
            [fukan.canvas.core.typing :as typing]
            [fukan.cozo.db :as db]
            [fukan.cozo.query :as query]))

(defn- scope-tag
  "The structure tag a free law's first offender var is scoped to, or nil when nothing is to be
   prepended: `:global` declines the auto-scope, and a slot-derived law carries no owner because
   it already writes its owner's tag into its own body."
  [{:keys [scope owner]}]
  (case scope :global nil, nil owner, scope))

(defn ^{:malli/schema [:=> [:cat :any :any] :string]}
  compile-law
  "Compile a law's offender query → a CozoScript program: the vocab rules in its reference
   closure, its own `:rules`, helper rules, then the `?` entry. A non-global law's first offender
   var is bound by a prepended scope clause the ALGEBRA supplies (`structure/pin-clause`) — the
   same answer the query compiler's `(is …)` lowering gets, so a law and a query agree about what
   a sort's instances are. `index` is the `query/vocab-index`."
  [{:keys [offenders where rules] :as law} index]
  (let [st           (scope-tag law)
        ;; a scope naming no registered sort would pin nothing and let the law pass vacuously.
        ;; Refusing here makes it :unsupported instead, and `check` fails closed on that — an
        ;; unevaluated constraint cannot establish satisfaction.
        _            (when (and st (nil? (structure/structure-by-tag st)))
                       (throw (ex-info (str "law " (pr-str (:desc law)) " is scoped to " st
                                            ", which is not a registered sort")
                                       {:law (:desc law) :scope st})))
        scope-clause (when st (structure/pin-clause st (first offenders)))
        where*       (cond->> where scope-clause (cons scope-clause))
        [rule-lines body] (query/compile-body where* rules index offenders)]
    (str/join "\n" (concat rule-lines
                           [(str "?[" (str/join ", " (map query/cvar offenders)) "] := " body)]))))

(defn- laws-where
  "`[tag law]` for every law of a structure whose tag `select` admits, from the live registry."
  [select]
  (for [sdef (structure/all-structures) :when (select (:tag sdef)), law (structure/laws-of sdef)]
    [(:tag sdef) law]))

(defn- all-laws
  "`[tag law]` for every law `check` would run — the same set, from the live registry."
  []
  (laws-where (constantly true)))

;; ── the type-check hybrid: Cozo finds the leaf, Clojure runs malli ────────────
(defn- value-check-law
  "If `law` is an auto-generated scalar TYPE-CHECK law — its `:where` carries a
   `[(typing/value-valid? <target> ?v) ?ok]` clause (malli, not CozoScript-expressible) —
   return `{:tag :val-attr :target}`; else nil."
  [{:keys [where]}]
  (when-let [vv (some #(when (and (vector? %) (= 2 (count %)) (seq? (first %))
                                  (= 'fukan.canvas.core.typing/value-valid? (ffirst %)))
                         (first %))
                      where)]
    (let [vvar (nth vv 2)]
      {:target (second vv)
       :val-attr (some #(when (and (vector? %) (= 3 (count %)) (keyword? (nth % 1))
                                   (= vvar (nth % 2))) (nth % 1))
                       where)
       :tag (some #(when (and (vector? %) (= 3 (count %)) (= :structure/of (nth % 1))) (nth % 2))
                  where)})))

(defn- value-offenders
  "Run a type-check law as the hybrid: query each typed bucket for the instances of `tag`
   carrying a `val-attr` leaf (so the leaf keeps its real type), keep the ones whose value
   fails the malli `target`, and return their eids as offender rows."
  [cdb {:keys [tag val-attr target]}]
  (let [tag-s  (subs (str tag) 1)
        attr-s (subs (str val-attr) 1)
        validate-value (fn [v]
                         ;; The mirror stores keyword scalar values in t_str without the
                         ;; leading colon, matching query literal compilation. Rehydrate for
                         ;; the hybrid type-law check so :keyword slots validate the authored
                         ;; value rather than the storage encoding.
                         (if (= :keyword target) (keyword v) v))
        rows   (mapcat (fn [bucket]
                         (db/q cdb (str "?[x, v] := *" bucket "[x, '" attr-s "', v], "
                                        "*t_str[x, 'structure/of', '" tag-s "']")))
                       ["t_int" "t_str" "t_bool"])]
    (->> rows
         (filter (fn [[_ v]] (false? (typing/value-valid? target (validate-value v)))))
         (mapv (fn [[x _]] [x])))))

(def ^:dynamic *law-budget-ms*
  "The wall-clock ONE law may take before `check` stops waiting for it. Nil removes the bound.

   A law that overruns is reported as OVER-BUDGET, which `check` treats exactly as it treats a law
   that would not compile: an unevaluated sentence is neither satisfied nor refuted, so the model
   is undecidable and the report names the law. Without a bound, one pathological law is
   indistinguishable from a slow project — a cross-band conformance law that inlined a filtered
   generator held a 900-namespace run for 28 of its 40 law-seconds, and finding that took a
   profiling session rather than reading the exit report.

   120s is deliberately far above any law's honest cost (the slowest on a 900-namespace project is
   ~4s) — this bounds a pathology, it does not police a budget."
  120000)

(defn- bounded
  "Run `f` on a daemon thread, giving it `*law-budget-ms*`; `::over-budget` if it does not finish
   in time, and `f`'s own throw is re-thrown on this thread. The thread is INTERRUPTED and
   abandoned rather than waited on: a Cozo query is a native call that may not observe the
   interrupt, and the point of a budget is that the caller stops paying. Daemon, so an abandoned
   one cannot hold the JVM open at exit. The engine cannot be told to stop instead — `db/q` says
   why — so an abandoned query runs on beside the laws after it, costing them a core.

   The thread carries this run's stats collector (`db/with-stats`) and no other binding, so the
   queries it makes count in this run's stats."
  [f]
  (if-let [ms *law-budget-ms*]
    (let [p     (promise)
          stats db/*stats*
          t     (doto (Thread. ^Runnable
                               (fn []
                                 (binding [db/*stats* stats]
                                   (deliver p (try {:value (f)} (catch Throwable e {:thrown e})))))
                               "fukan-law")
              (.setDaemon true)
              (.start))]
      (if-let [r (deref p ms nil)]
        (if (contains? r :thrown) (throw (:thrown r)) (:value r))
        (do (.interrupt t) ::over-budget)))
    (f)))

(def ^:private structural-cache
  "The verdicts `check-structural` decided, kept in the snapshot scope on the three things any
   answer about a model depends on:

     `query/compiled-generation` — the vocabulary and the registered predicate ports; declaring a
       structure, a correspondence or a port bumps it, and the compiled rule index keys on the
       same value, so the two cannot disagree about whether the vocabulary moved.
     the db's snapshot id (`db/snapshot-id`) — which db, and which state of it: a db written to in
       place keeps its handle and gets a new id.
     `*law-budget-ms*` — a budget is part of the VERDICT, not of the question: the same laws over
       the same model decide or fail to decide depending on it.

   Being wrong here is a FALSE GREEN — the one output this project treats as worse than being
   slow. What makes it safe is that the key names every input the laws read."
  (db/cache! ::structural
             {:scope :snapshot
              :key   "the vocabulary generation, the db's snapshot id and the law budget"
              :bound 4
              :doc   "every law's verdict over one model — brian's design check spent half its 105 s re-deciding a model it had decided"}))

(defn- law-outcome
  "What became of one law's evaluation, as the stats name it."
  [r]
  (cond (:over-budget r) :over-budget
        (:unsupported r) :unsupported
        (:offenders r)   :fired
        :else            :held))

(defn- record-laws!
  "Put each law's cost on the run's stats (`db/with-stats`): `:laws`, one `{:structure :law :ms
   :rows :outcome}` per law, slowest first, with `:scans` — the stored relations its program joins
   with no key bound (`db/scans`) — when it has any, and `:laws-cached?`. A memo hit records the cost the
   laws had when they were evaluated — the cold cost — and says it was a hit, so a cached run
   never reads as a fast one."
  [results cached?]
  (when (db/stats?)
    (db/record! [:laws-cached?] (constantly cached?))
    (db/record! [:laws] (constantly
                         (->> results
                              (map (fn [r] (cond-> {:structure (:structure r) :law (:law r) :ms (:ms r)
                                                    :rows (count (:offenders r)) :outcome (law-outcome r)}
                                             (:scans r) (assoc :scans (:scans r)))))
                              (sort-by :ms >)
                              vec)))))

(defn- shared-plan
  "The relations two or more laws' programs derive (`query/shared-relations`), in the order they
   are held. A law that does not compile plans nothing; it is refused again when it is decided."
  [buckets laws]
  (binding [query/*attr-buckets* buckets]
    (let [index    (query/vocab-index)
          programs (for [[_ law] laws
                         :when (not (value-check-law law))
                         :let  [p (try (compile-law law index) (catch clojure.lang.ExceptionInfo _ nil))]
                         :when p]
                     p)]
      (query/shared-relations programs index))))

(defn- hold-plan!
  "Hold each relation of `plan` on `cdb`, in order, each with those before it held — and answer
   what `query/*held*` is then bound to. Each hold is bounded like a law (`bounded`): a held
   derivation is work a law would otherwise do inside its own budget, and must not escape it. A
   relation that overruns, or that the engine refuses to derive on its own, is left unheld — the
   laws reaching it derive it as they did, and are judged (over budget, refused) where they do.

   Starts from what is already held (`query/*held*`), and holds nothing again, so laws decided
   inside a reading that holds its own relations (`query/with-held`) read those rather than
   deriving them again."
  [cdb plan]
  (reduce (fn [held sym]
            (let [r (if (contains? held (#'query/rname sym))
                      held
                      (try (bounded #(binding [query/*held* held] (query/hold! cdb [sym])))
                           (catch clojure.lang.ExceptionInfo _ ::refused)))]
              (if (map? r) r held)))
          (or query/*held* {}) plan))

(declare evaluate-laws)

(defn- run-laws
  "Evaluate every law over `cdb` — the uncached body of `check-structural`, which holds the
   docstring that says what the result means.

   The relations two or more laws would each derive are held first (`shared-plan`), so each is
   derived once for the run: the laws are independent programs, and Cozo keeps nothing between
   programs. Holding changes what deciding a law costs, never its verdict."
  [cdb buckets laws]
  (let [plan    (shared-plan buckets laws)
        held    (hold-plan! cdb plan)]
    (try
      (binding [query/*held* held]
        (evaluate-laws cdb buckets laws))
      ;; only what this run held: what was held before it is its holder's to release
      (finally (query/release! cdb (apply dissoc held (keys query/*held*)))))))

(defn- evaluate-laws
  "Decide every law over `cdb`, each compiled against the relations `query/*held*` names.

   The vocab index is compiled INSIDE the bucket binding, with the same map every law then
   compiles against: a rule compiled with no bucket index in force reads a three-way union helper
   for every attribute instead of the one stored relation that holds it — and the index compiled
   outside would also miss the memo the laws go on to hit.

   Each law's wall clock rides its result as `:ms`, so the memo keeps the COLD cost of a law next to
   its verdict and a cached run can say what deciding it cost (`record-laws!`)."
  [cdb buckets laws]
  (let [index   (binding [query/*attr-buckets* buckets] (query/vocab-index))
        fired   (fn [tag law rows]
                  (cond-> {:structure tag :law (:desc law) :vars (vec (:offenders law))}
                    (:key law)  (assoc :key (:key law))
                    (seq rows)  (assoc :offenders (vec rows))))
        decide  (fn [tag law]
                  (if-let [vlaw (value-check-law law)]
                    (let [offs (bounded #(value-offenders cdb vlaw))]
                      (if (= offs ::over-budget)
                        {:structure tag :law (:desc law) :over-budget true}
                        (fired tag law offs)))
                    (let [unsupported (fn [stage e]
                                        {:structure tag :law (:desc law) :unsupported true
                                         :stage stage :reason (ex-message e)})
                          program     (try (binding [query/*attr-buckets* buckets]
                                             (compile-law law index))
                                           (catch clojure.lang.ExceptionInfo e (unsupported :compile e)))]
                      (if (map? program)
                        program
                        (let [scans (when (db/stats?) (try (db/scans (db/explain cdb program))
                                                           (catch clojure.lang.ExceptionInfo _ nil)))
                              rows  (try (bounded #(db/q cdb program))
                                        (catch clojure.lang.ExceptionInfo e (unsupported :evaluate e)))]
                          (cond-> (cond
                                    (map? rows)            rows
                                    (= rows ::over-budget) {:structure tag :law (:desc law) :over-budget true}
                                    :else                  (fired tag law rows))
                            (seq scans) (assoc :scans scans)))))))]
    (vec (for [[tag law] laws
               :let [t0     (System/nanoTime)
                     result (decide tag law)]]
           (assoc result :ms (Math/round (/ (- (System/nanoTime) t0) 1e6)))))))

(defn ^{:malli/schema [:=> [:cat :CozoDb] :any]}
  check-structural
  "Run every law over the Cozo db `cdb`, returning `[{:structure :law :offenders}]` (offenders
   = matched eid tuples, native handles) for laws that fire, `{:structure :law :unsupported true
   :stage :reason}` for laws whose form (or a vocab rule they read) isn't compiled yet — `:stage`
   says whether the COMPILER refused it or Cozo did, `:reason` is that refusal's own message,
   because a flag with no cause sends the reader off to call `compile-law` by hand — and
   `{:structure :law :over-budget true}` for one that outran `*law-budget-ms*`. A type-check law
   runs the hybrid (`value-offenders`); everything else compiles to CozoScript and runs.

   MEMOIZED on the model, the vocabulary and the budget (see `structural-cache`), because every
   law runs on every call and a consumer has no way to see that. A report counting three laws
   paid three full evaluations: brian's design check spent HALF its 105 seconds re-deciding a
   model it had already decided, which nothing in the API told it.

   ⚠ AN OVER-BUDGET VERDICT IS CACHED TOO, which is a real change: a law that outran the budget
   once no longer gets a second roll of the dice on a retry. That is the honest reading of the
   budget — it is part of the verdict, and the key says so — but a caller who wants the retry
   wants a different budget, which misses the memo by construction."
  [cdb]
  (let [k      [(query/compiled-generation) (db/snapshot-id cdb) *law-budget-ms*]
        fresh? (volatile! false)
        results (db/cached structural-cache k
                           (fn [] (vreset! fresh? true)
                             (db/timed :laws #(run-laws cdb (query/buckets-of cdb) (all-laws)))))]
    (record-laws! results (not @fresh?))
    results))

(defn ^{:malli/schema [:=> [:cat :CozoDb :any] :any]}
  structural-where
  "`check-structural`'s roll-call over the laws of the structures whose tag `select` admits, and
   only those — what a reading that owns a tier of the vocabulary runs over its own model. The
   same results, the same budget and the same stats (`:laws`, the `:laws` phase); it never throws
   on an undecided law, which comes back `:unsupported` or `:over-budget` for the caller to say.

   Not memoized: a selection is a function, which no key can name, and the readings that use it
   decide one model once."
  [cdb select]
  (let [results (db/timed :laws #(run-laws cdb (query/buckets-of cdb) (vec (laws-where select))))]
    (record-laws! results false)
    results))

(defn ^{:malli/schema [:=> [:cat :CozoDb] :any]}
  check
  "Run every law over the Cozo db `cdb` and return its VIOLATIONS — `[{:structure :law :vars
   :offenders}]` (offenders are eid TUPLES, native handles; `:vars` is the law's offender var
   list, so a consumer rendering a multi-var row can say which column is which rather than
   printing four names in a line and leaving the reader to guess). THE check: it runs the same laws the kernel
   DEFINES (`structure/laws-of`/`all-structures`), which is why check lives here in the engine and
   not as a hollow shell in the kernel — evaluation is the engine's job, the kernel's is definition.
   Satisfaction is FAIL-CLOSED: if any law cannot be compiled, cannot be evaluated, or outran
   `*law-budget-ms*`, throws with every undecided law in ex-data. An unevaluated sentence is
   neither satisfied nor refuted, so returning a green violation list would be a false claim —
   and a law that outran its budget is unevaluated in exactly that sense, which is why it lands
   here rather than being rendered as a violation of the design."
  [cdb]
  (let [results     (check-structural cdb)
        undecided   (vec (filter (some-fn :unsupported :over-budget) results))]
    (when (seq undecided)
      (throw (ex-info (str "cannot decide model satisfaction: " (count undecided)
                           " law(s) could not be evaluated"
                           (when-let [over (seq (filter :over-budget undecided))]
                             (str " — " (count over) " over the " *law-budget-ms*
                                  "ms per-law budget"))
                           (apply str (for [{:keys [structure law stage reason]} undecided
                                            :when reason]
                                        (str "\n  " structure " — " (pr-str law)
                                             " (" (name stage) "): " reason))))
                      {:unsupported undecided})))
    ;; sorted by (structure, description) — the pair that identifies a law across runs, since
    ;; `:key` is optional and most laws carry none. Registry order is an accident of how the
    ;; namespaces happened to load, and a reader diffing two runs would read it as news.
    (->> (for [r results :when (:offenders r)]
           (select-keys r [:structure :law :key :vars :offenders]))
         (sort-by (juxt (comp str :structure) :law))
         vec)))

(defn- known-law-keys
  "Every `:key` across the laws `check` runs — the addressable worklist surface, from the
   same registry source (`all-laws`) check evaluates."
  []
  (into #{} (keep (comp :key second)) (all-laws)))

(defn- offender-rows
  "The raw offender ROWS of the law keyed `k` — the one place the key is resolved against what
   `check` actually ran.

   An UNKNOWN key throws (naming the known keys): a reader addressing a retired or misspelled
   law must fail the moment it runs, not report an empty worklist forever — the reader-side
   symmetric of the duplicate-law-key registration guard."
  [cdb k]
  (let [known (known-law-keys)]
    (when-not (contains? known k)
      (throw (ex-info (str "no law keyed " k " — known keys: " (str/join ", " (sort known)))
                      {:key k :known known})))
    (->> (check cdb) (filter #(= k (:key %))) (mapcat :offenders))))

(defn ^{:malli/schema [:=> [:cat :CozoDb :keyword] :any]}
  violations-of
  "The offender eids of the law keyed `k` — the generic reader behind every law-specific worklist
   fn (filter `check` by the law's stable `:key`, first offender var). Returns a set of eids;
   callers name them through `violation-names`, or take whole rows through `violation-rows`.
   An unknown key throws, in `offender-rows`."
  [cdb k]
  (set (map first (offender-rows cdb k))))

(defn ^{:malli/schema [:=> [:cat :CozoDb :keyword] [:set :string]]}
  violation-names
  "The `:entity/name` of every offender of the law keyed `k` — `violations-of` (offender eids)
   resolved through `query/entity`. The one home for the recurring worklist-reader shape."
  [cdb k]
  (set (map #(:entity/name (query/entity cdb %)) (violations-of cdb k))))

(defn ^{:malli/schema [:=> [:cat :CozoDb :any] :any]}
  offender-label
  "One offender cell as text. An eid answers with its entity's name; anything else IS its own
   name already and answers with itself.

   An offender does not have to be a node. A law may bind any var it likes, and the useful one is
   sometimes a VALUE — a type-reference reports the NAME it could not resolve, because the
   `^:value` Schema carrying it is anonymous and its eid says nothing anyone can act on. Resolving
   every cell as an eid turned that into a Cozo error against a name used as an entity id."
  [cdb x]
  (if (int? x)
    (let [e (query/entity cdb x)]
      ;; `:entity/id` and not the eid. An eid is minted by the build that produced this db, so a
      ;; label falling back to it names the same node differently on every run — and a report
      ;; nobody can diff across runs cannot be counted down. `:entity/id` is the natural key the
      ;; assembler resolved the node by, so it survives a rebuild.
      (or (:entity/name e) (:entity/id e) (str x)))
    (str x)))

(defn ^{:malli/schema [:=> [:cat :CozoDb :keyword] [:set [:vector :any]]]}
  violation-rows
  "Every offender ROW of the law keyed `k`, each cell resolved to its `:entity/name`.

   `violation-names` answers with the first offender var alone, which was enough while a law
   named one thing. A law that binds an EDGE — a band's undeclared dependency, an operation and
   the module it was claimed in — carries the whole finding in the row, and keeping only the
   first column throws away the half that says what to do about it."
  [cdb k]
  (set (map (fn [row] (mapv #(offender-label cdb %) row)) (offender-rows cdb k))))
