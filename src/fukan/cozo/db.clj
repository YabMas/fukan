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

(def ^:private writes
  "Bumped by every write to an already-open db — see `write-generation`."
  (atom 0))

(defn ^{:malli/schema [:=> [:cat] :int]}
  write-generation
  "A counter that moves whenever an ALREADY-OPEN db is written to. A db handle is mutable and
   keeps its identity across writes, so anything memoized per handle over the db's CONTENTS
   (`query/buckets-of`) keys on the handle AND this — the handle alone says which db, not which
   state of it.

   One counter for every handle rather than one per handle: the only consumer holds a single
   entry, so a write to some other db costs it at most one recompute, and a per-handle table
   would have to hold the handles it is meant to let go of."
  []
  @writes)

(defn ^{:malli/schema [:=> [:cat] :nil]}
  wrote!
  "Announce a write to an already-open db (`write-generation`). The substrate's one write path
   (`mirror/insert-datoms`) calls it; a fresh load needs none, because it makes a fresh handle."
  []
  (swap! writes inc)
  nil)

(defn ^{:malli/schema [:=> [:cat [:=> [:catn [:db :CozoDb]] :any]] :any]}
  with-db
  "Open a db, call `(f db)`, and close the db (even on throw). Returns f's value."
  [f]
  (let [db (open)]
    (try (f db) (finally (close db)))))
