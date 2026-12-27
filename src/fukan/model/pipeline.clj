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
            [fukan.canvas.core.structure :as structure]
            [fukan.canvas.core.substrate :as sub]
            [fukan.canvas.ingestion.canvas-source :as canvas-source]
            [fukan.model.extraction :as extraction]
            [fukan.cozo.build :as cozo-build]
            [fukan.cozo.db :as db]))

(defn- declared-instances
  "Every instance the namespaces `ns-syms` declare or the facts `planes` hold, by name."
  [ns-syms planes]
  (concat (for [n ns-syms, [_ v] (ns-interns n)
                :let [iv (when (bound? v) @v)] :when (sub/instance-value? iv)]
            [(sub/var-id v) iv])
          (mapcat val planes)))

(defn- pass-named
  "What the declaration of the sort `tag` names as its pass, `by`, for its instance `id`. A build
   that cannot find it is refused: without it the model would be short of nodes and say nothing."
  [tag id by]
  (or (try (some-> (requiring-resolve by) deref)
           (catch java.io.FileNotFoundException _ nil))
      (throw (ex-info (str id " is evaluated by " by ", which its sort " tag " names and nothing on the"
                           " classpath defines — the model would be missing what it derives")
                      {:sort tag :instance id :pass by}))))

(defn- wanted-producers
  "The passes a build of `ns-syms` and the facts `planes` runs, by name: a sort's declaration names
   the pass that evaluates one of its slots (`(pass :slot f)`), and an instance filling that slot, of
   the sort or a species of it, is what asks for it. A pass is `{:produce (fn [db] {plane roots}) :verify (fn [read-db full-db] nil)
   :stratum :code}`: `:stratum` and what it reads in `produce`; `:verify`, optional, refuses by
   throwing what it derived that the whole model would answer otherwise."
  [ns-syms planes]
  (into (sorted-map)
        (for [[id {:keys [tag scalars]}] (declared-instances ns-syms planes)
              {:keys [slot by]} (:passes (structure/structure-by-tag tag))
              :when (some? (get scalars (keyword "val" (name slot))))]
          [by (pass-named tag id by)])))

(defn- run-stage
  "Build `facts` over `ns-syms`, hand it to each producer of `stage`, and answer `[db made]` — the
   build, left open for the producers' `:verify`, and the planes they derive. A producer deriving a
   plane the build was given is refused: what it derives must be new."
  [ns-syms facts stage]
  (let [db   (cozo-build/model->cozo ns-syms facts)
        made (try (apply merge (for [[_ {p :produce}] stage] (p db)))
                  (catch Throwable t (db/close db) (throw t)))]
    (when-let [p (some (set (keys (:planes facts))) (keys made))]
      (db/close db)
      (throw (ex-info (str "a design producer derived the " (pr-str p) " plane, which the build was given")
                      {:plane p})))
    [db made]))

(defn- produce
  "`(f stages made)` — what the `wanted` producers derive, in two strata, and `stages`, each
   `[producers db]` with its build still open; every build is closed after.

   The CODE stratum (`:stratum :code`, the role pass) reads the design, the facts `planes` and the
   `code` (`{:roots :planes}`, or none): a description of who plays a role reads the code. The
   DESIGN stratum (the instantiation pass) reads the design, the facts `planes` and what the code
   stratum made — and no code, so a selection that reads the code otherwise than through what the
   code stratum made is refused by its `:verify`."
  [ns-syms planes code wanted f]
  (let [[by-code by-design] ((juxt filter remove) #(= :code (:stratum (val %))) wanted)
        open (atom [])]
    (try
      (let [made-a (when (seq by-code)
                     (let [[db made] (run-stage ns-syms {:roots (vec (:roots code))
                                                         :planes (merge (:planes code) planes)}
                                                by-code)]
                       (swap! open conj [by-code db])
                       made))
            made-b (when (seq by-design)
                     (let [[db made] (run-stage ns-syms {:planes (merge planes made-a)} by-design)]
                       (swap! open conj [by-design db])
                       made))]
        (f @open (merge made-a made-b)))
      (finally (doseq [[_ db] @open] (db/close db))))))

(defn ^{:malli/schema [:function [:=> [:cat [:vector :symbol] :map] :map]
                       [:=> [:cat [:vector :symbol] :map :map] :map]]}
  produced-planes
  "The planes the passes a build runs derive: the instance-vars of `ns-syms`, the facts
   `planes` (`{label roots}`) and — for the producers of the code stratum — the `code`
   (`{:roots :planes}`, none by default), built only when some producer wants them, and handed to
   each producer that does. `{}` when none does, without building anything. A producer whose
   plane is one of the build's is refused: what it derives must be new."
  ([ns-syms planes] (produced-planes ns-syms planes nil))
  ([ns-syms planes code]
   (let [wanted (wanted-producers ns-syms planes)]
     (if (empty? wanted) {} (produce ns-syms planes code wanted (fn [_ made] made))))))

(defn ^{:malli/schema [:function [:=> [:cat [:vector :symbol] :map :map] :CozoDb]
                       [:=> [:cat [:vector :symbol] :map :map :map] :CozoDb]]}
  build-produced
  "The full model of `ns-syms` and `facts` (`{:roots :planes}`), with what the passes
   derive (`produce`: the code stratum over `ns-syms`, the facts `design-planes` and the `code` —
   `facts` itself by default; the design stratum over the design and what the code stratum made)
   and each producer's `:verify` run against the build it read and the full model before it is
   returned, so a derivation that read what only the full model holds is refused, not built on.
   With no producer wanting the build, exactly `model->cozo`."
  ([ns-syms facts design-planes] (build-produced ns-syms facts design-planes facts))
  ([ns-syms facts design-planes code]
   (let [wanted (wanted-producers ns-syms design-planes)]
     (if (empty? wanted)
       (cozo-build/model->cozo ns-syms facts)
       (produce ns-syms design-planes code wanted
                (fn [stages made]
                  (let [full (cozo-build/model->cozo ns-syms (update facts :planes merge made))]
                    (try
                      (doseq [[stage db] stages, [_ {v :verify}] stage :when v] (v db full))
                      full
                      (catch Throwable t (db/close full) (throw t))))))))))

(defn ^{:malli/schema [:=> [:cat [:or :Path [:vector :Path]]] :CozoDb]}
  build-model
  "Build the model — the unified native Cozo structure substrate. Requires the canvas namespaces
   (interning their instance-vars), gathers the extraction FACTS through the plug-point (when
   `code-root` names an existing source tree AND a fact extractor is registered), and assembles
   canvas + code into one Cozo db via `model->cozo` — the :calls graph wired as natural-key refs and
   resolved in the one assembly pass, and the grammar reflected. Pass nil (or build with no extractor
   registered) for the design model alone. `code-root` may also be several paths, as a vector: those
   that exist are handed to the extractor together, and none existing builds the design alone.
   What a pass derives from the design joins it (`build-produced`)."
  [code-root]
  (let [nss   (canvas-source/require-canvas-namespaces!)
        roots (if (sequential? code-root)
                (filterv #(.exists (io/file %)) code-root)
                (when (and code-root (.exists (io/file code-root))) code-root))
        facts (if (seq roots)
                (db/timed :extract #(extraction/extract-facts roots))
                {:roots []})]
    (build-produced nss facts {})))
