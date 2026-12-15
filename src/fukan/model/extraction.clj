(ns fukan.model.extraction
  "The extraction plug-point: a slot for a project's custom code extractor.

   fukan ships only this mechanic — a place to register ONE extractor (a fn
   `code-root -> structure-db`) and a runner. A project supplies its own custom
   extractor for its own code (fukan-on-itself's is the Clojure extractor over
   fukan's `src/`). build-model consults this registry rather than naming any
   specific extractor, so the pipeline stays generic.

   Splitting a custom extractor into reusable pieces later — a programming-language
   layer, architecture-sets — is deferred; there's no second target to justify it
   yet."
  (:refer-clojure :exclude []))

(defonce ^{:private true :fukan/state "the registered fact extractor — a plug-point"} fact-extractor (atom nil))

(defn ^{:malli/schema [:=> [:cat :any] :Unit]}
  register-fact-extractor!
  "Register the project's FACT extractor: a fn `code-root -> {:roots :planes}` (the
   engine-agnostic extraction facts the native Cozo build consumes — unlabelled roots, and
   roots under a plane label). Everything an extractor knows arrives as roots; the build
   runs no extractor code after assembly. A project registers one; this replaces any
   previous."
  [f]
  (reset! fact-extractor f)
  nil)

(defn ^{:malli/schema [:=> [:cat [:or :Path [:vector :Path]]] :Facts]}
  extract-facts
  "Run the registered fact extractor over `code-root` — one source root, or several paths as a
   vector — returning its `{:roots :planes}`
   facts — or `{:roots []}` when none is registered (a design-only build)."
  [code-root]
  (if-let [f @fact-extractor]
    (f code-root)
    {:roots []}))

;; ── design producers: facts derived from the design itself ───────────────────

(defonce ^{:private true :fukan/state "the registered design producers — a plug-point"} design-producers (atom {}))

(defn ^{:malli/schema [:=> [:cat :keyword :map] :Unit]}
  register-design-producer!
  "Register a DESIGN producer under `k`: `{:wants? (fn [ns-syms planes] bool) :produce (fn [db]
   {plane roots}) :verify (fn [read-db full-db] nil) :stratum :code}`. Where it `:wants?` the
   namespaces and facts a build is given, the build first assembles what its STRATUM reads and
   hands it to `:produce`: the code stratum (`:stratum :code`) the design, the facts and the code;
   the design stratum (the default) the DESIGN alone — those namespaces and facts, no code — and
   what the code stratum made; the planes it answers join the facts of the full build,
   and `:verify` (optional) is then given both, to refuse — by throwing — what it derived from the
   design that the whole model would answer otherwise. A producer still adds facts and nothing else
   (THE TEST); what is new is that it reads the design it adds to, so it must read only what no
   producer adds, and `:verify` is where it proves so. A tier registers one when it loads; the
   kernel names none."
  [k producer]
  (swap! design-producers assoc k producer)
  nil)

(defn ^{:malli/schema [:=> [:cat] [:map-of :keyword :map]]}
  design-producers-registered
  "Every registered design producer, by key."
  []
  @design-producers)

