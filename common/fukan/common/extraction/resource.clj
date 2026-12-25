(ns fukan.common.extraction.resource
  "The RESOURCE producer: the resources a project defines with the library `fukan.resource`, read out of
   its source as forms and never evaluated. Each `(Resource Name \"…\" {…})` is one `Resource`, under the
   key of its var, which is how a design that names the var means the same one.

   What it cannot read throws: a resource missing from the model would leave the laws about it with
   nothing to say, and nothing would tell why."
  (:require [clojure.string :as str]
            [fukan.canvas.core.structure :as s]
            [fukan.canvas.core.substrate :as sub]
            [fukan.common.extraction.source :refer [qualify read-file source-files]]))

(def ^:private library "fukan.resource")

(defn- fn-name
  "The function a definition names under `slot`: a quoted, qualified symbol."
  [slot definition form file]
  (when-let [named (get definition slot)]
    (let [sym (when (and (seq? named) (= 'quote (first named))) (second named))]
      (when-not (qualified-symbol? sym)
        (throw (ex-info (str "a Resource names its " slot " as a quoted, qualified symbol — " (:path file) ":"
                             (:line (meta form)) " gives " (pr-str named))
                        {:file (:path file) :slot slot})))
      {:rk slot :card :optional
       :targets [(s/value-literal->iv :fukan.common.vocab.code.resource/FnName (str sym))]})))

(defn- resource-root [file form]
  (let [[_ resource-name doc definition] form]
    (when-not (and (symbol? resource-name) (string? doc) (map? definition))
      (throw (ex-info (str "a Resource is a name, a docstring and a map — " (:path file) ":" (:line (meta form)))
                      {:file (:path file)})))
    [(str (:ns file) "/" resource-name)
     (sub/->InstanceValue :fukan.common.vocab.code.resource/Resource (str resource-name) doc nil
                          (into [] (keep #(fn-name % definition form file)) [:start :stop])
                          false)]))

(defn extract-roots
  "The resources defined under `paths`, as `{:roots [[id InstanceValue]…]}`: none for a project that does
   not use the library."
  [paths]
  {:roots (vec (for [f (mapcat source-files paths)
                     :when (str/includes? (slurp f) library)
                     :let [file (or (read-file f)
                                    (throw (ex-info (str "the Resource producer could not read " f) {:unreadable (str f)})))]
                     form (:forms file)
                     :when (and (seq? form) (= [library "Resource"] (qualify file (first form))))]
                 (resource-root file form)))})
