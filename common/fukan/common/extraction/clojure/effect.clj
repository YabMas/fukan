(ns fukan.common.extraction.clojure.effect
  "Clojure grounding for the generic code `Effect` vocabulary.

   This namespace is the PL-specific classifier: given clj-kondo var-usages — and, for Java
   interop, its class usages and instance invocations — it attributes direct effects to what holds
   them: a function, a method, or a namespace's own forms, as the caller's `holder-of` says. The generic `Effect` structure
   and direct `effectful` predicate live in `fukan.common.vocab.code.effect`; consumers
   express transitive reach with path composition."
  (:refer-clojure :exclude []))

(def ^:private effect-by-callee
  "Fully-qualified callee var -> the effect it performs.
   CONSEQUENTIAL effects: :io/:state/:spawn. CODE-LOADING: :require. REFLECTION: :reflect.
   PARTIALITY: :throws.
   Logging/monitoring (println/print/prn/pr/printf/flush, clojure.tools.logging,
   tap>) is deliberately absent: observational, not a hazard. A project's OWN monitoring is
   exempted per function instead — see `observational-effects`."
  (merge
   (zipmap '[clojure.core/slurp clojure.core/spit clojure.core/line-seq clojure.core/file-seq
             clj-kondo.core/run!]
           (repeat :io))
   (zipmap '[clojure.core/swap! clojure.core/reset! clojure.core/swap-vals! clojure.core/reset-vals!
             clojure.core/alter clojure.core/alter-var-root clojure.core/ref-set clojure.core/vreset!
             clojure.core/commute clojure.core/send clojure.core/send-off]
           (repeat :state))
   ;; PROCESS START — runs another program. Distinct from :io: what the started program does is
   ;; outside this one's model entirely. `clojure.java.shell/sh` is listed by var, so it wins over
   ;; the namespace's :io below.
   (zipmap '[babashka.process/process babashka.process/shell babashka.process/sh
             babashka.process/exec clojure.java.shell/sh]
           (repeat :spawn))
   ;; CODE-LOADING — runs the loaded namespace's top-level forms (requiring-resolve loads too).
   (zipmap '[clojure.core/require clojure.core/use clojure.core/load clojure.core/load-file
             clojure.core/load-string clojure.core/requiring-resolve]
           (repeat :require))
   ;; REFLECTION — looks a var/namespace up by symbol; loads no code, so distinct from :require.
   (zipmap '[clojure.core/resolve clojure.core/ns-resolve clojure.core/find-ns clojure.core/the-ns]
           (repeat :reflect))
   (zipmap '[clojure.core/throw] (repeat :throws))))

(def ^:private effect-by-ns
  "Callee namespace -> effect, for whole namespaces that are effectful regardless of var."
  {"clojure.java.io"    :io
   "clojure.java.shell" :io})

(def ^:private observational-effects
  "The effects a function marked `^:observational` does not answer for: the recording kinds. Such a
   function exists to note what happened — a run's cost into a stats atom — and writing that down
   changes nothing its callers compute.

   The exemption is the marked function's OWN direct effects and nothing wider. Its callers keep
   every effect they perform themselves, and its `:calls` edges stay, so an effect it reaches
   through something it calls still reaches its callers. A partial or process-starting monitor
   (`:throws`, `:spawn`, …) is not observational, and keeps those."
  #{:io :state})

(defn unobserved
  "`effs`, the direct effects of a function marked `^:observational`, less the ones it does not
   answer for (`observational-effects`); nil when none remain."
  [effs]
  (not-empty (into #{} (remove observational-effects) effs)))

(defn- callee-effect
  "The effect a callee, namespace symbol `to` and name symbol `nm`, performs."
  [to nm]
  (or (effect-by-callee (symbol (str to) (str nm)))
      (effect-by-ns (str to))))

(def ^:private effect-by-constructor
  "Constructed Java class -> the effect constructing it performs."
  {"java.lang.ProcessBuilder" :spawn})

(def ^:private effect-by-instance-method
  "[receiver class, instance method name] -> the effect calling it performs.

   clj-kondo reports an instance invocation by METHOD NAME alone — it knows no receiver type — so
   one of these is recognised only in a definition that also NAMES the receiver class: a call on it
   (`(Runtime/getRuntime)`), a type hint (`^Runtime rt`), a construction. That reads
   `(.exec (Runtime/getRuntime) …)` and `(.exec ^Runtime rt …)`, and cannot read an `.exec` whose
   receiver's class is known only somewhere else (a parameter typed by its caller); guessing from
   the name alone would make every `.exec` a process start."
  {["java.lang.Runtime" "exec"] :spawn})

(defn- constructs?
  "Is this clj-kondo class usage a CONSTRUCTION — `(C. …)`, `(new C …)`, `(C/new …)`?

   A construction is reported as a non-call usage whose form extent is WIDER than the class name
   (it opens at the form's paren); every other non-call usage — a type hint, `(instance? C x)`, the
   class as a value, the `:import` — spans exactly the name."
  [{:keys [call method-name row col name-row name-col]}]
  (if call
    (= "new" method-name)
    (boolean (and name-row (or (not= row name-row) (not= col name-col))))))

(defn op-interop-effects
  "Map {holder #{effect-kw ...}} from clj-kondo's `java-class-usages` and
   `instance-invocations`, neither of which names its enclosing var. `holder-of` places one: it maps
   a file and a `[row col]` position to `[holder definition]` — what performs what is written there,
   and the one form of it that holds the position — or nil. A construction of a classified class, and
   a classified instance method called in a definition that names its receiver class (see
   `effect-by-instance-method`), attribute that effect. The receiver is looked for in the one
   definition, not the whole holder: a namespace's forms say nothing of each other's receivers."
  [java-class-usages instance-invocations holder-of]
  (let [owned  (fn [pos us]
                 (keep (fn [u] (when-let [o (and (first (pos u)) (holder-of (:filename u) (pos u)))]
                                 [o u]))
                       us))
        cls-us (owned (juxt :row :col) java-class-usages)
        names  (reduce (fn [m [o u]] (update m o (fnil conj #{}) (:class u))) {} cls-us)
        ctors  (for [[o u] cls-us
                     :let  [e (and (constructs? u) (effect-by-constructor (:class u)))]
                     :when e]
                 [o e])
        meths  (for [[o u] (owned (juxt :name-row :name-col) instance-invocations)
                     [[cls m] e] effect-by-instance-method
                     :when (and (= m (:method-name u)) (contains? (names o) cls))]
                 [o e])]
    (reduce (fn [acc [[holder _] e]] (update acc holder (fnil conj #{}) e)) {} (concat ctors meths))))

(defn op-effects
  "Map {holder #{effect-kw ...}} from clj-kondo var-usages. Every resolvable call to a
   classified-effectful callee attributes that effect to what holds the call, as `holder-of` a usage
   says (nil: nothing does). These are direct effects; transitive reach is a graph reading."
  [var-usages holder-of]
  (reduce (fn [acc {:keys [to name] :as u}]
            (if-let [[h eff] (when-let [eff (and to name (callee-effect to name))]
                               (when-let [h (holder-of u)] [h eff]))]
              (update acc h (fnil conj #{}) eff)
              acc))
          {} var-usages))
