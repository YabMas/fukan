(ns fukan.model.pipeline
  "Build pipeline (lean-kernel, design decision (ii)).

   The structure substrate IS the model. `build-model` ingests the defstructure canvas specs
   (canvas/**/*.clj) — the DESIGN surface — into one native Cozo structure substrate, and, when
   given a source tree, merges the code structures extracted from it onto the SAME graph.
   Specification and implementation then live together on one assertable graph (fukan's thesis),
   so a `check` surfaces model↔code drift via the correspondence laws (which live in their own
   concern, the code-vocab correspondence, and run whenever they are loaded).

   The pipeline names no specific extractor: it runs whatever the project registered at the
   `fukan.model.extraction` plug-point (fukan-on-itself registers its Clojure extractor over
   `src/` in `fukan.infra.model`)."
  (:require [clojure.java.io :as io]
            [fukan.canvas.ingestion.canvas-source :as canvas-source]
            [fukan.model.extraction :as extraction]
            [fukan.cozo.build :as cozo-build]
            [fukan.cozo.db :as db]))

(defn ^{:malli/schema [:=> [:cat [:or :Path [:vector :Path]]] :CozoDb]}
  build-model
  "Build the model — the unified native Cozo structure substrate. Requires the canvas namespaces
   (interning their instance-vars), gathers the extraction FACTS through the plug-point (when
   `code-root` names an existing source tree AND a fact extractor is registered), and assembles
   canvas + code into one Cozo db via `model->cozo` — the :calls graph wired as natural-key refs and
   resolved in the one assembly pass, and the grammar reflected. Pass nil (or build with no extractor
   registered) for the design model alone. `code-root` may also be several paths, as a vector: those
   that exist are handed to the extractor together, and none existing builds the design alone."
  [code-root]
  (let [nss   (canvas-source/require-canvas-namespaces!)
        roots (if (sequential? code-root)
                (filterv #(.exists (io/file %)) code-root)
                (when (and code-root (.exists (io/file code-root))) code-root))
        facts (if (seq roots)
                (db/timed :extract #(extraction/extract-facts roots))
                {:roots []})]
    (cozo-build/model->cozo nss facts)))
