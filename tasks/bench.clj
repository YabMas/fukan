(ns tasks.bench
  "The consumer corpus and its count gate (G4 of the performance reference architecture).

     clojure -M:bench                      run every entry of bench/corpus.edn, compare each with
                                           bench/baseline.edn, exit 1 on any difference
     clojure -M:bench --only nido/check    one entry (repeatable)
     clojure -M:bench --accept \"why\"       write what ran as the new baseline, the reason kept
                                           beside it — the one way a counter may move

   Each entry runs one fukan verb, in a JVM of its own, over a consumer's tree exported at a
   pinned revision, so between two runs only fukan has changed. What is compared is what does
   not move with the machine: how many queries the verb ran and the rows they answered, the
   relations it held and their rows, each law's outcome, the stored relations the laws' plans read
   whole (`db/scans`), the exit, and a digest of the answer
   itself — a faster fukan that answers differently is a regression this catches first.
   Wall clock is printed beside them and never compared: one machine at one load is no baseline.

   Lives off `src/` (reachable via the `.` classpath root, like `tasks.kondo`): it is tooling,
   not part of the model."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.java.shell :as sh]
            [clojure.pprint :as pp]
            [clojure.string :as str]))

(def ^:private root
  "This fukan checkout — the one under test."
  (.getCanonicalFile (io/file ".")))

(def ^:private bench-dir (io/file root "bench"))

(def ^:private private-dir
  "Where inputs a consumer does not publish are kept: `$FUKAN_BENCH_PRIVATE`, else ~/.fukan-bench."
  (io/file (or (System/getenv "FUKAN_BENCH_PRIVATE")
               (str (System/getProperty "user.home") "/.fukan-bench"))))

(defn- resolved-args [args]
  (mapv #(-> % (str/replace "{{bench}}" (str bench-dir)) (str/replace "{{private}}" (str private-dir))) args))

(defn- missing-inputs
  "The files a `{{private}}` argument names that are not on this machine."
  [args]
  (for [a args
        :when (str/includes? a "{{private}}")
        :let [f (io/file (last (str/split (str/replace a "{{private}}" (str private-dir)) #"=")))]
        :when (not (.exists f))]
    (str f)))

(defn- expand-home [p]
  (if (str/starts-with? p "~/") (str (System/getProperty "user.home") (subs p 1)) p))

(defn- repo-of [{:keys [name repo]}]
  (let [env (str "FUKAN_BENCH_REPO_" (-> name (str/split #"/") first str/upper-case (str/replace #"[^A-Z0-9]" "_")))]
    (expand-home (or (System/getenv env) repo))))

(defn- sh! [& args]
  (let [{:keys [exit err] :as r} (apply sh/sh args)]
    (when-not (zero? exit)
      (throw (ex-info (str (str/join " " (take-while string? args)) " failed: " err) r)))
    r))

(defn- tree
  "The entry's tree exported at its revision, made once and kept under .cpcache/bench-trees."
  [{:keys [rev paths] :as entry}]
  (let [repo (repo-of entry)
        dir  (io/file root ".cpcache" "bench-trees" (str (.getName (io/file repo)) "-" rev))]
    (when-not (.exists (io/file dir ".exported"))
      (.mkdirs dir)
      (sh! "sh" "-c" (str "git -C '" repo "' archive " rev " -- " (str/join " " paths)
                          " | tar -x -C '" dir "'"))
      (spit (io/file dir ".exported") rev))
    dir))

(defn- digest [^String s]
  (let [md (java.security.MessageDigest/getInstance "SHA-256")]
    (subs (format "%064x" (BigInteger. 1 (.digest md (.getBytes s "UTF-8")))) 0 16)))

(defn- answer-digest
  "A digest of what the verb answered, less the fukan revision an EDN answer names (`:fukan`) —
   that moves with every fukan commit and says nothing about the answer."
  [out]
  (digest (or (when (str/starts-with? (str/trim out) "{")
                (try (pr-str (dissoc (edn/read-string out) :fukan)) (catch Exception _ nil)))
              out)))

(defn- counters
  "What one run of the verb cost and answered, as numbers that do not move with the machine."
  [{:keys [queries held laws]} exit out]
  {:exit      exit
   :answer    (answer-digest out)
   :queries   (:count queries 0)
   :rows      (:rows queries 0)
   :held      (count held)
   :held-rows (reduce + 0 (keep :rows held))
   :laws      (into (sorted-map) (frequencies (map (comp name :outcome) laws)))
   :scans     (into (sorted-map) (frequencies (mapcat :scans laws)))})

(defn- run-entry [{:keys [name args] :as entry}]
  (let [dir   (tree entry)
        stats (java.io.File/createTempFile "fukan-bench" ".edn")
        args  (resolved-args args)
        alias (pr-str {:aliases {:fk {:extra-paths ["."]
                                      ;; Lexicon too: a tree's own pin of it is of its day, and
                                      ;; would win over fukan's
                                      :extra-deps  {'fukan/fukan {:local/root (str root)}
                                                    'io.github.YabMas/lexicon
                                                    {:local/root (str (io/file root "lexicon"))}}
                                      :jvm-opts    ["-Dclj-reload.auto-init=false"
                                                    (str "-Dfukan.cache.dir=" (io/file root ".cpcache" "fukan-bench"))]}}})
        t0    (System/nanoTime)
        {:keys [exit out err]} (apply sh/sh (concat ["clojure" "-Sdeps" alias "-M:fk" "-m" "fukan.cli"
                                                     ;; before the first verb: the whole invocation's cost
                                                     "--stats" (str stats)]
                                                    args [:dir (str dir)]))
        secs  (/ (- (System/nanoTime) t0) 1e9)
        st    (try (edn/read-string (slurp stats)) (catch Exception _ {}))]
    (.delete stats)
    (when-not (#{0 1} exit)
      (binding [*out* *err*] (println name "exited" exit "\n" (str/join "\n" (take-last 5 (str/split-lines err))))))
    {:name name :counters (counters st exit out) :secs secs :phases (:phases st)}))

(defn- baseline-file [] (io/file bench-dir "baseline.edn"))

(defn- read-baseline []
  (let [f (baseline-file)] (if (.exists f) (edn/read-string (slurp f)) {})))

(defn- fukan-rev []
  (str/trim (:out (sh/sh "jj" "log" "-r" "@-" "--no-graph" "-T" "commit_id.short()" :dir (str root)))))

(defn- diff-lines [was now]
  (for [k (sort (into (set (keys was)) (keys now)))
        :when (not= (get was k) (get now k))]
    (str "    " (name k) ": " (pr-str (get was k)) " → " (pr-str (get now k)))))

(defn -main [& argv]
  (let [opts   (loop [o {:only #{}} [a b & more :as as] argv]
                 (cond (empty? as)         o
                       (= a "--only")      (recur (update o :only conj b) more)
                       (= a "--accept")    (recur (assoc o :accept b) more)
                       :else               (throw (ex-info (str "unknown argument " a) {}))))
        corpus (cond->> (edn/read-string (slurp (io/file bench-dir "corpus.edn")))
                 (seq (:only opts)) (filter #((:only opts) (:name %))))
        base   (read-baseline)
        runs   (doall (for [e corpus
                            :let [missing (missing-inputs (:args e))]
                            :when (or (empty? missing)
                                      (do (println "skipping" (:name e) "— its private inputs are not here:"
                                                   (str/join ", " missing))
                                          false))]
                        (do (println "running" (:name e) "…") (flush)
                            (run-entry e))))
        diffs  (for [{:keys [name counters]} runs
                     :let [was (get-in base [name :counters])]
                     :when (not= was counters)]
                 [name was counters])]
    (println)
    (doseq [{:keys [name counters secs]} runs]
      (println (format "%-22s %6d queries %9d rows %3d held %8d held rows  %s  %.1fs"
                       name (:queries counters) (:rows counters) (:held counters)
                       (:held-rows counters) (:answer counters) secs)))
    (cond
      (:accept opts)
      (let [;; an entry the corpus no longer has leaves the baseline with it, unless only some
            ;; entries ran
            kept (if (seq (:only opts)) base (select-keys base (map :name corpus)))
            now  (into (sorted-map) kept)
            now  (reduce (fn [m {:keys [name counters]}]
                           (-> m
                               (assoc-in [name :counters] counters)
                               (update-in [name :accepted] (fnil conj [])
                                          {:fukan (fukan-rev) :reason (:accept opts)})))
                         now runs)]
        (spit (baseline-file) (with-out-str (pp/pprint now)))
        (println "\naccepted:" (:accept opts)))

      (seq diffs)
      (do (println "\nthe counters moved — find out why; if it is meant, run again with --accept \"<why>\":")
          (doseq [[name was now] diffs]
            (println " " name (if was "" "(no baseline)"))
            (doseq [l (diff-lines was now)] (println l)))
          (shutdown-agents)
          (System/exit 1))

      :else (println "\nevery counter is where the baseline has it"))
    (shutdown-agents)))
