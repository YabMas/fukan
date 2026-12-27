(ns canvas.architecture.orchestration.pipeline
  "Self-spec: fukan's model-build pipeline (`fukan.model.pipeline`).

   `build-model` is the single public entry point. It requires the canvas design specs
   (canvas-source/require-canvas-namespaces!) and, given a code-root, folds the extracted code
   facts (extraction/extract-facts) onto the same graph, assembling both natively into one Cozo
   substrate (cozo-build/model->cozo) — design + implementation unified (fukan's thesis). It names
   no specific extractor — it runs whatever the project registered. Collaborators are cross-module
   var-refs (the seams)."
  (:require [canvas.architecture.kernel.structure :as structure]
            [fukan.common.vocab.code.operation :refer [Operation]] [fukan.common.vocab.code.module :refer [Module]]
            [canvas.architecture.cozo.build :as cozo-build]
            [canvas.architecture.cozo.db :as cozo-db]
            [canvas.architecture.ingestion.source :as canvas-source]
            [canvas.architecture.ingestion.extraction :as extraction]))

(Module model-pipeline
  "The model-build pipeline — the single build entry point."
  (Operation build-model
    "Ingest the canvas design specs + fold the extracted code into one native Cozo substrate:
     require the canvas namespaces, gather the extraction facts through the plug-point, and
     assemble canvas + code via model->cozo. The source is one root, or several paths as a vector;
     those that exist are extracted together, and none existing builds the design alone."
    {:signature [:=> [:catn [:source [:or extraction/Path [:vector extraction/Path]]]] cozo-db/CozoDb]
     :performs  [:io :require :throws :state]
     :delegates [canvas-source/require-canvas-namespaces! extraction/extract-facts build-produced]})
  (Operation produced-planes
    "The planes the passes a build's instances name derive, in two strata: the code stratum over the
     canvas namespaces, the given facts and the code (none by default); the design stratum over the
     namespaces, the facts and what the code stratum made, without code — when some producer wants
     them; empty, building nothing, when none does. A producer deriving a plane the build was given
     is refused."
    {:signature [:function [:=> [:catn [:ns-syms [:vector :symbol]] [:planes :map]] :map]
                 [:=> [:catn [:ns-syms [:vector :symbol]] [:planes :map] [:code :map]] :map]]
     :performs  [:throws :state :require]
     :delegates [structure/structure-by-tag cozo-build/model->cozo cozo-db/close]})
  (Operation build-produced
    "The full model with what the design producers derive — the code stratum over the design and
     the code, the design stratum over the design and what the code stratum made — each producer's
     verification run against the build it read and the full model before it is returned; exactly
     model->cozo when no producer wants the build."
    {:signature [:function [:=> [:catn [:ns-syms [:vector :symbol]] [:facts :map] [:design-planes :map]] cozo-db/CozoDb]
                 [:=> [:catn [:ns-syms [:vector :symbol]] [:facts :map] [:design-planes :map] [:code :map]] cozo-db/CozoDb]]
     :performs  [:throws :state :require]
     :delegates [structure/structure-by-tag cozo-build/model->cozo cozo-db/close]}))
