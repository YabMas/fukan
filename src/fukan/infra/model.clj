(ns fukan.infra.model
  "Model lifecycle: hold the structure substrate db (the model — design decision (ii)),
   offering load / refresh / get. `load-model` invokes the build pipeline, which ingests the
   defstructure canvas specs into one native Cozo structure substrate (merging the extracted
   code when given a source tree). The held Cozo db is closed on each reload.

   This is also the DEFAULT composition root — for fukan and for any consumer alike. It
   registers the Clojure fact extractor (with the Lexicon and Resource producers' roots merged onto its own) at
   the `fukan.model.extraction` plug-point; nothing
   here is fukan-specific, so a Clojure project consumes it as-is. A project targeting another
   language writes its own composition root and registers its own extractor. The type dialect
   needs no wiring — `fukan.common.typing.malli` self-registers when it loads (required below to
   guarantee it is). `check` is not wired: it lives in `fukan.cozo.law` (the engine) and callers
   require it directly — no registry.

   The Clojure facts it registers are remembered on disk (`remembered-roots`, under
   `$FUKAN_CACHE_DIR` or the JVM's temp dir) by a key naming everything they are a function of, so
   a tree read again unchanged is not extracted again."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [fukan.common]
            [fukan.canvas.core.substrate :as sub]
            [fukan.model.extraction :as extraction]
            [fukan.model.pipeline :as pipeline]
            [fukan.cozo.db :as cozo-db]
            [fukan.cozo.query :as cq]
            [fukan.common.extraction.core :as target]
            [fukan.common.extraction.lexicon.domain :as domain]
            [fukan.common.extraction.resource :as resource]))

;; Register the project FACT extractor: two producers over one source tree, each contributing
;; the facts of its own PLANE — the Clojure source as code, the project's Lexicon declarations as
;; its domain. The labels are this composition's to choose; the kernel stamps what it is handed.
;; One slot, because a Lexicon view points at the namespace declaring it by name, and a reference
;; across planes resolves only when both sets of roots assemble together. The Lexicon producer
;; adds nothing for a project that does not declare its domain with the Lexicon library.
;; ── the Clojure extraction, remembered ───────────────────────────────────────────────────────
;; Extraction is most of what a build with code costs (clj-kondo's analysis alone is ~5s over a
;; 330-namespace tree), and a harness reads the same unchanged tree many times over — a design
;; stage reading the fabric round after round, with only its facts and ledger moving. So the
;; Clojure facts are kept on disk under a key naming EVERYTHING they are a function of, and read
;; back instead of extracted again when the key recurs:
;;
;;   - the paths as given and the directory they are relative to (ids and filenames come from them),
;;   - the path and bytes of every file under them (what clj-kondo and the digests read),
;;   - every file of the clj-kondo configuration that applies (`.clj-kondo` from here upward, and
;;     the user's own), whose `:lint-as` and hooks change what the analysis sees,
;;   - the extractor itself: the bytes of every fukan source on the classpath, and the path of every
;;     jar (clj-kondo's, Clojure's — a jar's path names its version).
;;
;; A key that recurs therefore names the same answer; anything else is extracted afresh. The
;; Lexicon producer is not remembered: it reads vocabularies from the classpath, which no key here
;; names, and costs a fraction of a second.

(def ^:private remembered-max
  "How many remembered extractions are kept; the oldest beyond it are deleted. A key names the
   fukan checkout too, so every worktree of fukan and every consumer tree it reads holds a slot of
   its own; at eight, a few worktrees reading two projects evicted one another."
  16)

(defn- remembered-dir
  "Where extractions are remembered: the `fukan.cache.dir` property, else `$FUKAN_CACHE_DIR`, else
   the JVM's temp dir. The property is how fukan's own tests keep their store apart (`:test` in
   deps.edn): every test tree is a fresh temp dir, a key never seen again, and in the shared store
   they evicted the extractions consumers read back — seven of eight slots on one machine."
  []
  (io/file (or (System/getProperty "fukan.cache.dir") (System/getenv "FUKAN_CACHE_DIR")
               (System/getProperty "java.io.tmpdir"))
           "fukan-extraction"))

(defn- files-under
  "Every regular file under `f` (itself when it is one), sorted by path, skipping the `.cache` dirs
   below `f`. Where `f` itself sits says nothing: a tree checked out under a `.cache` is read whole."
  [^java.io.File f]
  (let [root (.toPath f)]
    (->> (file-seq f)
         (remove (fn [^java.io.File x] (some #(= ".cache" (str %)) (.relativize root (.toPath x)))))
         (filter #(.isFile ^java.io.File %))
         (sort-by str))))

(defn- kondo-config-dirs
  "The clj-kondo configuration directories that apply to a process working in `dir`: every
   `.clj-kondo` from `dir` upward, and the user's own."
  [dir]
  (concat (->> (iterate #(.getParentFile ^java.io.File %) (.getAbsoluteFile (io/file dir)))
               (take-while some?)
               (map #(io/file % ".clj-kondo"))
               (filter #(.isDirectory ^java.io.File %)))
          (filter #(.isDirectory ^java.io.File %)
                  [(io/file (or (System/getenv "XDG_CONFIG_HOME") (str (System/getProperty "user.home") "/.config"))
                            "clj-kondo")])))

(defn- extractor-sources
  "What names the extractor's own code: every fukan source under each classpath directory that
   holds a `fukan/` tree, and the path of each jar."
  []
  (for [entry (str/split (System/getProperty "java.class.path") (re-pattern java.io.File/pathSeparator))
        :let  [f (io/file entry)]
        x     (cond (.isDirectory f) (let [d (io/file f "fukan")] (when (.isDirectory d) (files-under d)))
                    (.isFile f)      [entry])]
    x))

(defn- remembered-key
  "The key naming everything the Clojure facts for `paths` are a function of, or nil when it could
   not be taken.

   Not where the tree sits: `paths` are named as given, so a relative path names the same files in
   any checkout of the same tree, and the facts extracted from it are the same bytes there — a
   tree checked out afresh for one reading (a change's base) reads back what another checkout of
   it kept. A clj-kondo configuration is named by its files' place inside its `.clj-kondo`
   directory and their bytes, in the order the directories apply."
  ([paths] (remembered-key (System/getProperty "user.dir") paths))
  ([dir paths]
  (try
    (let [md   (java.security.MessageDigest/getInstance "SHA-256")
          add! (fn [^String s] (.update md (.getBytes s "UTF-8")) (.update md (byte-array 1)))
          file! (fn [^String nm ^java.io.File f] (add! nm) (.update md (java.nio.file.Files/readAllBytes (.toPath f))) (.update md (byte-array 1)))]
      (add! "fukan-extraction/2")
      (add! (pr-str (vec paths)))
      ;; a relative path read against `dir`, as the extractor reads it against the process's
      ;; directory, and each file named under the path as given
      (doseq [p paths
              :let [root (let [f (io/file p)] (if (.isAbsolute f) f (io/file dir p)))
                    rp   (.toPath (.getAbsoluteFile ^java.io.File root))]
              ^java.io.File f (files-under root)]
        (file! (str (io/file p (str (.relativize rp (.toPath (.getAbsoluteFile f)))))) f))
      ;; one holding no configuration (a `.cache` alone) configures nothing, so it names nothing:
      ;; whether a tree sits under such a directory does not change what is extracted from it
      (doseq [^java.io.File d (kondo-config-dirs dir)
              :let [fs (files-under d)]
              :when (seq fs)]
        (add! "clj-kondo")
        (let [base (.toPath (.getAbsoluteFile d))]
          (doseq [^java.io.File f fs]
            (file! (str (.relativize base (.toPath (.getAbsoluteFile f)))) f))))
      (doseq [x (extractor-sources)] (if (string? x) (add! x) (file! (str x) x)))
      (.formatHex (java.util.HexFormat/of) (.digest md)))
    (catch Exception _ nil))))

(def ^:private readers
  {'fukan.canvas.core.substrate.InstanceValue sub/map->InstanceValue
   'fukan.canvas.core.substrate.Ref           sub/map->Ref})

(defn- remembered-roots
  "`(extract paths)`, read back from a remembered extraction under the same key when there is one,
   and remembered when there is not, unless the tree changed while it was being extracted."
  [extract paths]
  (let [k (remembered-key paths)
        f (when k (io/file (remembered-dir) (str k ".edn")))]
    (or (when (and f (.isFile f))
          (try (let [facts (edn/read-string {:readers readers} (slurp f))]
                 (.setLastModified f (System/currentTimeMillis))
                 (cozo-db/record! [:extraction] (constantly {:remembered true :key (subs k 0 12)}))
                 facts)
               (catch Exception _ nil)))
        (let [facts (extract paths)
              _     (cozo-db/record! [:extraction] (constantly {:remembered false :key (some-> k (subs 0 12))}))]
          ;; the key was taken before the files were read again to extract them: a tree that moved in
          ;; between was not extracted as the one the key names, so what came of it is kept under none
          (when (and f (= k (remembered-key paths)))
            (try
              (let [dir (remembered-dir)
                    tmp (io/file dir (str k ".edn.tmp" (System/nanoTime)))]
                (.mkdirs dir)
                (spit tmp (binding [*print-namespace-maps* false *print-meta* false *print-length* nil *print-level* nil]
                            (pr-str facts)))
                (java.nio.file.Files/move (.toPath tmp) (.toPath f)
                                          (into-array java.nio.file.CopyOption [java.nio.file.StandardCopyOption/REPLACE_EXISTING
                                                                                java.nio.file.StandardCopyOption/ATOMIC_MOVE]))
                (doseq [old (drop remembered-max (sort-by #(- (.lastModified ^java.io.File %)) (filter #(str/ends-with? (str %) ".edn") (.listFiles dir))))]
                  (.delete ^java.io.File old)))
              (catch Exception _ nil)))
          facts))))

(defn- ^{:malli/schema [:=> [:cat :any] :Facts]}
  extract-project-facts
  "The project's facts for `root` — one source root, or several paths, directories or single
   files, as a vector: the Clojure source as the code plane, its Lexicon declarations as the
   domain plane, and the resources it defines as a third."
  [root]
  (let [paths (if (sequential? root) (vec root) [root])
        code  (:roots (remembered-roots target/extract-roots paths))] ; target -> fukan.common.extraction.core
    {:planes {"code"   code
              ;; the domain's commands are realized by the code's methods
              "domain" (:roots (domain/extract-roots paths code))
              "resources" (:roots (resource/extract-roots paths))}}))

(extraction/register-fact-extractor! extract-project-facts)

(defonce ^{:private true :fukan/state "the held model of a session — a handle, rebuilt on reload"} state (atom {:cozo nil :src nil}))

(defn- hold!
  "Hold the model — the `cozo` db consumers read — closing the prior Cozo db first."
  [cozo src]
  (when-let [old (:cozo @state)] (cozo-db/close old))
  (reset! state {:cozo cozo :src src}))

(defn ^{:malli/schema [:=> [:cat [:or :Path [:vector :Path]]] :StructureDb]} load-model
  "Build (or reload) the model for `src` — one source root, or several as a vector — the native
   Cozo build (canvas design + the code extracted from `src`, on one graph). `build-model` requires every canvas namespace first, so
   the instance-var scan + the extraction facts are available."
  [src]
  (let [model (pipeline/build-model src)]
    (hold! model src)
    (println "Loaded model:"
             (count (cq/q '[:find ?e :where [?e :structure/of _]] model)) "structures,"
             (count (cq/q '[:find ?r :where [?r :rel/kind _]] model)) "relations")
    model))

(defn ^{:malli/schema [:=> [:cat] :StructureDb]} get-model
  "The current model (Cozo structure substrate), or nil if not loaded."
  []
  (:cozo @state))

(defn ^{:malli/schema [:=> [:cat] :Path]}
  get-src
  [] (:src @state))

(defn ^{:malli/schema [:=> [:cat] :StructureDb]} refresh-model
  "Rebuild the model from the last src path."
  []
  (if-let [src (:src @state)]
    (load-model src)
    (do (println "No src path set. Use load-model first.") nil)))
