(ns fukan.infra.model
  "Model lifecycle: hold the structure substrate db (the model — design decision (ii)),
   offering load / refresh / get. `load-model` invokes the build pipeline, which ingests the
   defstructure canvas specs into one native Cozo structure substrate (merging the extracted
   code when given a source tree). The held Cozo db is closed on each reload.

   This is also the DEFAULT composition root — for fukan and for any consumer alike. It
   registers the Clojure fact extractor (with the Lexicon producer's roots merged onto its own) at
   the `fukan.model.extraction` plug-point; nothing
   here is fukan-specific, so a Clojure project consumes it as-is. A project targeting another
   language writes its own composition root and registers its own extractor. The type dialect
   needs no wiring — `fukan.common.typing.malli` self-registers when it loads (required below to
   guarantee it is). `check` is not wired: it lives in `fukan.cozo.law` (the engine) and callers
   require it directly — no registry."
  (:require [fukan.common]
            [fukan.model.extraction :as extraction]
            [fukan.model.pipeline :as pipeline]
            [fukan.cozo.db :as cozo-db]
            [fukan.cozo.query :as cq]
            [fukan.common.extraction.core :as target]
            [fukan.common.extraction.lexicon :as lexicon]))

;; Register the project FACT extractor: two producers over one source tree, each contributing
;; the facts of its own PLANE — the Clojure source as code, the project's Lexicon declarations as
;; its domain. The labels are this composition's to choose; the kernel stamps what it is handed.
;; One slot, because a Lexicon view points at the namespace declaring it by name, and a reference
;; across planes resolves only when both sets of roots assemble together. The Lexicon producer
;; adds nothing for a project that does not declare its domain with the Lexicon library.
(defn- ^{:malli/schema [:=> [:cat :any] :Facts]}
  extract-project-facts
  "The project's facts for `root` — one source root, or several paths, directories or single
   files, as a vector: the Clojure source as the code plane, its Lexicon declarations as the
   domain plane."
  [root]
  (let [paths (if (sequential? root) (vec root) [root])]
    {:planes {"code"   (:roots (target/extract-roots paths))    ; target -> fukan.common.extraction.core
              "domain" (:roots (lexicon/extract-roots paths))}}))

(extraction/register-fact-extractor! extract-project-facts)

(defonce ^:private state (atom {:cozo nil :src nil}))

(defn- hold!
  "Hold the model — the `cozo` db consumers read — closing the prior Cozo db first."
  [cozo src]
  (when-let [old (:cozo @state)] (cozo-db/close old))
  (reset! state {:cozo cozo :src src}))

(defn ^{:malli/schema [:=> [:cat :Path] :StructureDb]} load-model
  "Build (or reload) the model for `src` — the native Cozo build (canvas design + the code
   extracted from `src`, on one graph). `build-model` requires every canvas namespace first, so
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
