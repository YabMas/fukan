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

(defn- wanted-producers
  [ns-syms planes]
  (filter (fn [[_ {:keys [wants?]}]] (wants? ns-syms planes)) (extraction/design-producers-registered)))

(defn- produce
  "`(f design-db made)` over the design of `ns-syms` and the facts `planes`, built alone, with
   `made` — what the `wanted` producers derive from it; the design db is closed after."
  [ns-syms planes wanted f]
  (let [design (cozo-build/model->cozo ns-syms {:planes planes})]
    (try
      (let [made (apply merge (for [[_ {p :produce}] wanted] (p design)))]
        (when-let [p (some (set (keys planes)) (keys made))]
          (throw (ex-info (str "a design producer derived the " (pr-str p) " plane, which the build was given")
                          {:plane p})))
        (f design made))
      (finally (db/close design)))))

(defn ^{:malli/schema [:=> [:cat [:vector :symbol] :map] :map]}
  produced-planes
  "The planes the registered design producers derive from the design: the instance-vars of
   `ns-syms` and the facts `planes` (`{label roots}`), built ALONE — no code — when some producer
   wants them, and handed to each producer that does. `{}` when none does, without building
   anything. A producer whose plane is one of `planes` is refused: what it derives must be new."
  [ns-syms planes]
  (let [wanted (wanted-producers ns-syms planes)]
    (if (empty? wanted) {} (produce ns-syms planes wanted (fn [_ made] made)))))

(defn ^{:malli/schema [:=> [:cat [:vector :symbol] :map :map] :CozoDb]}
  build-produced
  "The full model of `ns-syms` and `facts` (`{:roots :planes}`), with what the design producers
   derive from the design — `ns-syms` and the facts `design-planes` (`{}` for a canvas alone), no
   code — and each producer's
   `:verify` run against the design and the full model before it is returned, so a derivation that
   read what only the full model holds is refused, not built on. With no producer wanting the
   build, exactly `model->cozo`."
  [ns-syms facts design-planes]
  (let [wanted (wanted-producers ns-syms design-planes)]
    (if (empty? wanted)
      (cozo-build/model->cozo ns-syms facts)
      (produce ns-syms design-planes wanted
               (fn [design made]
                 (let [full (cozo-build/model->cozo ns-syms (update facts :planes merge made))]
                   (try
                     (doseq [[_ {v :verify}] wanted :when v] (v design full))
                     full
                     (catch Throwable t (db/close full) (throw t)))))))))

(defn ^{:malli/schema [:=> [:cat [:or :Path [:vector :Path]]] :CozoDb]}
  build-model
  "Build the model — the unified native Cozo structure substrate. Requires the canvas namespaces
   (interning their instance-vars), gathers the extraction FACTS through the plug-point (when
   `code-root` names an existing source tree AND a fact extractor is registered), and assembles
   canvas + code into one Cozo db via `model->cozo` — the :calls graph wired as natural-key refs and
   resolved in the one assembly pass, and the grammar reflected. Pass nil (or build with no extractor
   registered) for the design model alone. `code-root` may also be several paths, as a vector: those
   that exist are handed to the extractor together, and none existing builds the design alone.
   What a registered design producer derives from the design joins it (`build-produced`)."
  [code-root]
  (let [nss   (canvas-source/require-canvas-namespaces!)
        roots (if (sequential? code-root)
                (filterv #(.exists (io/file %)) code-root)
                (when (and code-root (.exists (io/file code-root))) code-root))
        facts (if (seq roots)
                (db/timed :extract #(extraction/extract-facts roots))
                {:roots []})]
    (build-produced nss facts {})))
