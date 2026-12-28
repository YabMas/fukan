(ns fukan.cozo.db
  "The Cozo engine seam — a thin wrapper over `cozo-clj`.

   `open` makes an in-memory Cozo db; `q` runs a CozoScript script and returns its
   `:rows` (a vector of row-vectors), throwing on a failed query so callers don't
   have to inspect the `:ok` flag. The JNI native lib auto-downloads on first
   `open` (to `~/.cozo_java_native_lib/`). This is the only namespace that knows
   `cozo-clj` exists; everything else speaks CozoScript strings + row vectors."
  (:require [clojure.string :as str]
            [cozo-clj.core :as cozo]))

(defn ^{:malli/schema [:=> [:cat] :CozoDb]}
  open
  "Open a fresh in-memory Cozo database."
  []
  (cozo/open-db))

(defn ^{:malli/schema [:=> [:cat :CozoDb] :any]}
  close
  "Close a Cozo database, releasing its native resources."
  [db]
  (cozo/close-db db))

(def ^:dynamic *stats*
  "An atom that every query run under it adds its cost to (`with-stats`), or nil, which costs
   nothing. What it holds is described at `with-stats`."
  nil)

(def ^:private slow-ms
  "A query this many milliseconds or slower is kept in the stats by itself (`:slow`), not only
   summed: a slow run then names the query that made it slow. At a second it named nothing on the
   readings it was for, whose time is a few dozen derivations of 0.1–1 s each."
  100)

(def ^:private slow-kept
  "How many slow queries the stats keep — the slowest, since the slowest is the one to read."
  20)

(defn- digest
  "A short, stable name for a script: the first 12 hex digits of its SHA-256."
  [^String script]
  (let [md (java.security.MessageDigest/getInstance "SHA-256")]
    (subs (apply str (map #(format "%02x" %) (.digest md (.getBytes script "UTF-8")))) 0 12)))

(defn- entry
  "The script's entry rule — from its last `?[` on, cut at 600 characters: what a reader of a slow
   query recognises it by. The rules before it are the vocabulary, and the same in every query."
  [^String script]
  (let [i (str/last-index-of script "?[")
        e (if i (subs script i) script)]
    (if (> (count e) 600) (str (subs e 0 600) "…") e)))

(def ^:dynamic ^:private *phase*
  "The innermost phase `timed` is running, which a query's cost is also added under."
  nil)

(defn- ^:observational note-query!
  "Add one query's cost — `ns` nanoseconds, the `rows` it answered, whether it `failed` — to
   `stats`, keeping it among the `:slow` when it was."
  [stats script ns rows failed]
  (let [ms (/ ns 1e6)]
    (swap! stats
           (fn [s]
             (cond-> (-> s
                         (update-in [:queries :count] (fnil inc 0))
                         (update-in [:queries :ms] (fnil + 0) ms)
                         (update-in [:queries :rows] (fnil + 0) (or rows 0)))
               failed (update-in [:queries :failed] (fnil inc 0))
               *phase* (-> (update-in [:by-phase *phase* :count] (fnil inc 0))
                           (update-in [:by-phase *phase* :ms] (fnil + 0) ms))
               (>= ms slow-ms)
               (update :slow (fn [xs]
                               (->> (conj (vec xs) (cond-> {:ms (Math/round ^double ms) :rows rows
                                                            :digest (digest script) :entry (entry script)}
                                                     failed (assoc :failed true)))
                                    (sort-by :ms >)
                                    (take slow-kept)
                                    vec))))))))

(defn- ^:observational measured
  "Answer `(run)`, a query's rows, adding its cost to `stats` whether it answered or threw."
  [stats script run]
  (let [t0   (System/nanoTime)
        rows (volatile! ::failed)]
    ;; a query that threw never delivered its rows, which is how the finally tells the two apart
    (try (vreset! rows (run))
         (finally
           (let [failed? (= ::failed @rows)]
             (note-query! stats script (- (System/nanoTime) t0) (when-not failed? (count @rows)) failed?))))
    @rows))

(defn ^{:malli/schema [:=> [:cat :CozoDb :string [:? :map]] [:vector :any]]}
  q
  "Run CozoScript `script` against `db` and return its `:rows` (a vector of
   row-vectors). With a `params` map, the entries are bound as `$name` variables
   in the script (data crosses as JSON — no string interpolation needed).
   `cozo-clj` throws an ex-info carrying the engine's error on a failed query.

   Under `*stats*` its cost is added to them, whether it answered or threw.

   ⚠ NO QUERY HERE CARRIES A `:timeout`, and the reason is measured (2026-12-12, cozo-clj 0.7.5):
   Cozo implements one by starting a native thread that sleeps out the WHOLE timeout, whether or
   not the query is long done — 500 queries under `:timeout 60` left 517 threads asleep, and the
   test suite died on `failed to spawn thread`. It would not have stopped the pathologies it was for
   either: Cozo looks at its kill flag between a recursion's epochs (a 0.5 s timeout stopped one at
   506 ms) but never inside a join (a three-way product ran its 9.7 s to the end). And `::running`,
   which `::kill` needs the id from, waits for the running query to finish before it answers. So a
   caller's wall clock (`law/*law-budget-ms*`) stops the WAITING, and a runaway query runs on,
   abandoned — concurrently, since queries do not serialize, so what it costs the rest is a core."
  ([db script] (q db script nil))
  ([db script params]
   (if-let [stats *stats*]
     (measured stats script #(:rows (cozo/query db script params)))
     (:rows (cozo/query db script params)))))

(defn ^{:malli/schema [:=> [:cat :CozoDb :string] [:vector :any]]}
  explain
  "Cozo's plan for `script` over `db` — the rows of `::explain`, one per operation of each rule:
   `[stratum rule-index rule-name position op relation joins-on filters bindings]`. Plans; runs
   nothing, and counts as no query in the stats."
  [db script]
  (:rows (cozo/query db (str "::explain {\n" script "\n}") nil)))

(defn ^{:malli/schema [:=> [:cat [:vector :any]] [:vector :string]]}
  scans
  "The stored relations a plan (`explain`) joins with no key prefix bound — each read whole and
   materialized to be joined, where a bound prefix would have been a seek. One entry per such join,
   sorted, so a program's scans compare across runs.

   A count that does not move with the machine: a law whose program gains one reads a whole
   relation where it read a range, which a wall clock shows only once the relation is large."
  [plan]
  (let [at (into {} (map (fn [[s r _ pos op rel]] [[s r pos] [op rel]])) plan)]
    (vec (sort (for [[s r _ pos op] plan
                     :when (= "stored_mat_join" op)
                     :let  [[lop rel] (at [s r (inc pos)])]
                     :when (= "load_stored" lop)]
                 (str/replace (str rel) #"^:" ""))))))

;; ── what a run cost ──────────────────────────────────────────────────────────

(defn ^{:malli/schema [:=> [:cat [:=> [:cat] :any]] :map]}
  with-stats
  "Call `(f)` collecting what it cost, and answer `{:value <f's answer> :stats <what it cost>}`.
   The stats are data, for whoever called to keep, compare or print:

     :queries  {:count :ms :rows :failed :compile-ms} — every query `q` ran: how many, their
               summed wall clock, the rows they answered, how many threw, and the time spent
               compiling them before they ran (`clocked`, by the query compiler)
     :by-phase `{phase {:count :ms}}` — the same queries, under the innermost phase they ran in
     :slow     the slowest queries of `slow-ms` or more, each `{:ms :rows :digest :entry}` — its
               entry rule as text and a digest of the whole script, so the same query is
               recognised across runs
     :phases   `{phase ms}` from `timed` — where the run's time went, stage by stage
     :caches   `{cache {:hits :misses}}` — every ask of a declared cache (`cached`)
     …         and whatever the layers above `record!` — per-law costs, held relations, the
               model's size

   A count of rows is the measure that does not move with the machine: a run at twice the load
   takes longer and derives exactly the same rows, so compare runs by their rows first and by
   their milliseconds only on one host at one time.

   Collecting costs a clock read and an atom update per query; not collecting costs nothing.
   Nested calls collect into the innermost."
  [f]
  (let [stats (atom {})
        value (binding [*stats* stats] (f))]
    {:value value :stats @stats}))

(defn ^{:malli/schema [:=> [:cat] :boolean]}
  stats?
  "Whether a run is collecting its stats — what a caller asks before computing something only the
   stats would hold."
  []
  (some? *stats*))

(defn ^{:malli/schema [:=> [:cat [:vector :any] :any [:* :any]] :nil]
       :observational true}
  record!
  "Under `with-stats`, apply `f` (with `args`) to the stats at `path`; nothing otherwise.

   `^:observational`: writing a run's cost down changes nothing its callers compute, so the
   effect model does not count this function's own `swap!` — and only that: a caller's own
   effects are its own."
  [path f & args]
  (when-let [stats *stats*]
    (swap! stats #(apply update-in % path f args)))
  nil)

(defn ^{:malli/schema [:=> [:cat [:vector :any] [:=> [:cat] :any]] :any]}
  clocked
  "Call `(f)`, adding its wall clock in milliseconds to the stats at `path` when collecting, and
   answer what it answers."
  [path f]
  (if *stats*
    (let [t0 (System/nanoTime)]
      (try (f)
           (finally (record! path (fnil + 0) (/ (- (System/nanoTime) t0) 1e6)))))
    (f)))

(defn ^{:malli/schema [:=> [:cat :keyword [:=> [:cat] :any]] :any]}
  timed
  "Call `(f)`, adding its wall clock in milliseconds to the stats' `[:phases phase]` when
   collecting, and answer what it answers. A phase timed twice sums. The queries `f` runs are also
   counted under it (`:by-phase`), unless a phase inside it claims them."
  [phase f]
  (if *stats*
    (let [t0 (System/nanoTime)]
      (try (binding [*phase* phase] (f))
           (finally (record! [:phases phase] (fnil + 0) (Math/round (/ (- (System/nanoTime) t0) 1e6))))))
    (f)))

;; ── snapshots: a db handle's contents, named ───────────────────────────────────

(def ^{:private true :fukan/state "per-handle snapshot bookkeeping — what the snapshot scope keys on"} handles
  "handle → `{:serial :writes :held}` for every handle a snapshot was asked of: which db it is
   (`:serial`, handed out once), how many times it has been written since (`:writes`), and how
   many derived relations are held on it now (`:held`). Weak, so naming a snapshot never keeps a
   closed db alive; a handle's equality is identity."
  (java.util.Collections/synchronizedMap (java.util.WeakHashMap.)))

(def ^{:private true :fukan/state "the serial counter snapshot ids are made of"} serials
  "The last serial `handles` handed out."
  (atom 0))

(defn- handle-state
  "`cdb`'s entry in `handles`, made on first ask."
  [cdb]
  (locking handles
    (or (.get ^java.util.Map handles cdb)
        (let [st {:serial (swap! serials inc) :writes 0 :held 0}]
          (.put ^java.util.Map handles cdb st)
          st))))

(defn- update-handle!
  "Apply `f` to `cdb`'s entry in `handles`, and answer the new entry."
  [cdb f]
  (locking handles
    (let [st (f (handle-state cdb))]
      (.put ^java.util.Map handles cdb st)
      st)))

(defn ^{:malli/schema [:=> [:cat :CozoDb] [:tuple :int :int]]}
  snapshot-id
  "The id of what `cdb` holds NOW: `[serial writes]`. A db handle is mutable and keeps its
   identity across writes, so the handle alone says which db, not which state of it — this says
   both. Two snapshots with one id hold the same rows; a write to `cdb` gives it a new id, and a
   write to any other handle leaves it alone. Everything memoized over a db's contents keys on it
   (the snapshot scope — `cache!`)."
  [cdb]
  (let [{:keys [serial writes]} (handle-state cdb)]
    [serial writes]))

(defn ^{:malli/schema [:=> [:cat :CozoDb] :nil]}
  wrote!
  "Announce a write to `cdb`, already open: it now holds a new snapshot (`snapshot-id`). The
   substrate's one write path (`mirror/insert-datoms`) calls it; a fresh load needs none, because
   it makes a fresh handle.

   Refuses — before anything can read the result — a write while derived relations are held on
   `cdb` (`holding!`): their rows were derived from the snapshot the write ends, and every program
   reading them would answer for a db that no longer exists."
  [cdb]
  (let [{:keys [held]} (handle-state cdb)]
    (when (pos? held)
      (throw (ex-info (str "a write to a db with " held " derived relation(s) held on it — release them first:"
                           " their rows answer for the snapshot this write ends")
                      {:held held}))))
  (update-handle! cdb #(update % :writes inc))
  nil)

(defn ^{:malli/schema [:=> [:cat :CozoDb :int] :nil]}
  holding!
  "Count `n` more (or, negative, fewer) derived relations held on `cdb` — what `wrote!` refuses a
   write under. The engine's `hold!` and `release!` call it."
  [cdb n]
  (update-handle! cdb #(update % :held + n))
  nil)

;; ── reuse: every cache answers to one registry ───────────────────────────────────

(def scopes
  "The four lifetimes a reused value may have, and nothing else:

     :operation   one reading, one render, one law run — a batch loader; dies with the call
     :snapshot    one db's contents (`snapshot-id` is in the key); dies with a write
     :vocabulary  the registered vocabulary (`structure/vocabulary-generation` is in the key)
     :persistent  content-addressed disk state, keyed by everything it was derived from"
  #{:operation :snapshot :vocabulary :persistent})

(def ^{:private true :fukan/state "the cache registry itself"} registry
  "name → `{:manifest :entries}` for every cache `cache!` declared. `:entries` is an access-ordered
   `LinkedHashMap` that drops its eldest entry past the bound — a hit costs a hash lookup, which a
   cache asked twenty thousand times in one build (the malli validators) needs."
  (atom {}))

(defn- lru
  "An access-ordered map of at most `bound` entries, the least recently used dropped first."
  [bound]
  (proxy [java.util.LinkedHashMap] [16 0.75 true]
    (removeEldestEntry [_] (> (.size ^java.util.Map this) bound))))

(defn ^{:malli/schema [:=> [:cat :keyword :map] :keyword]}
  cache!
  "Declare a cache — its manifest, a map of `:scope` (one of `scopes`), `:key` (what the key is
   made of, in words), `:bound` (entries kept; the least recently used is dropped past it) and
   `:doc` — and answer its name, for `cached`. Declaring it again keeps the manifest new and
   drops what it held.

   The one way to keep a derived value beyond the call that derived it: a reused value whose
   lifetime, key and bound nobody wrote down is how two caches come to disagree about one fact."
  [nm {:keys [scope bound] :as manifest}]
  (when-not (contains? scopes scope)
    (throw (ex-info (str "cache " nm ": scope " scope " is not one of " scopes) {:cache nm :manifest manifest})))
  (when-not (pos-int? bound)
    (throw (ex-info (str "cache " nm ": a cache is bounded — give :bound a positive count") {:cache nm :manifest manifest})))
  (swap! registry assoc nm {:manifest (assoc manifest :name nm) :entries (lru bound)})
  nm)

(defn ^{:malli/schema [:=> [:cat :keyword :any [:=> [:cat] :any]] :any]}
  cached
  "The value the cache `nm` (`cache!`) holds for key `k`, or `(f)` — kept under `k`, the least
   recently used entry dropped past the cache's bound. Under `with-stats` each ask is counted in
   `:caches`, `{nm {:hits :misses}}`.

   `k` must be EVERYTHING the value was derived from, compared by value: a key that leaves an
   input out serves a stale value, which is the one failure a cache must not have."
  [nm k f]
  (let [^java.util.Map entries (:entries (or (get @registry nm)
                                              (throw (ex-info (str "no cache " nm " — declare it with cache!") {:cache nm}))))
        [hit? v] (locking entries
                   (if (.containsKey entries k) [true (.get entries k)] [false nil]))]
    (if hit?
      (do (record! [:caches nm :hits] (fnil inc 0)) v)
      ;; derived outside the lock: two threads missing at once both derive, and agree
      (let [v (f)]
        (locking entries (.put entries k v))
        (record! [:caches nm :misses] (fnil inc 0))
        v))))

(defn ^{:malli/schema [:=> [:cat :keyword] :nil]}
  clear-cache!
  "Drop everything the cache `nm` holds. For a caller that changed an input the key cannot see —
   a test standing in its own vocabulary under `with-redefs`."
  [nm]
  (when-let [^java.util.Map entries (:entries (get @registry nm))]
    (locking entries (.clear entries)))
  nil)

(defn ^{:malli/schema [:=> [:cat] [:vector :map]]}
  caches
  "Every declared cache's manifest, with `:size`, the entries it holds now."
  []
  (vec (for [[_ {:keys [manifest entries]}] (sort-by key @registry)]
         (assoc manifest :size (locking entries (.size ^java.util.Map entries))))))

(defn ^{:malli/schema [:=> [:cat [:=> [:catn [:db :CozoDb]] :any]] :any]}
  with-db
  "Open a db, call `(f db)`, and close the db (even on throw). Returns f's value."
  [f]
  (let [db (open)]
    (try (f db) (finally (close db)))))
