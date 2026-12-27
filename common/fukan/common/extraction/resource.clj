(ns fukan.common.extraction.resource
  "The RESOURCE producer: the resources a project defines with the library `fukan.resource`, read out of
   its source as forms and never evaluated. Each `(Resource Name \"…\" {…})` is one `Resource`, under the
   key of its var, which is how a design that names the var means the same one. A namespace that registers
   resources is one `Registry`, and one that names `part` is one `Unpacking`.

   What it cannot read throws: a resource missing from the model would leave the laws about it with
   nothing to say, and nothing would tell why."
  (:require [clojure.string :as str]
            [fukan.canvas.core.structure :as s]
            [fukan.canvas.core.substrate :as sub]
            [fukan.common.extraction.source :refer [qualify read-file source-files]]))

(def ^:private library "fukan.resource")
(def ^:private system-library "fukan.system")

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

(defn- names? [file form in own] (= [in own] (qualify file form)))

(defn- registry-root
  "The `Registry` the namespace of `file` is, from the forms after its `ns`, or nil when it registers nothing."
  [file]
  (let [own      (remove #(and (seq? %) (contains? '#{ns comment} (first %))) (:forms file))
        register #(and (seq? %) (names? file (first %) system-library "register"))]
    (when-let [registered (seq (filter register own))]
      [(str "registry " (:ns file))
       (sub/->InstanceValue :fukan.common.vocab.code.resource/Registry (str (:ns file)) nil
                            (when-let [other (first (remove register own))]
                              {:val/also (if (seq? other) (str/join " " (take 2 other)) (pr-str other))})
                            [{:rk :registers :card :many
                              :targets (vec (for [[_ resource] registered]
                                              (sub/->Ref (str/join "/" (qualify file resource)))))}]
                            false)])))

(defn- unpacking-root
  "The `Unpacking` in `file`, or nil when it names `part` nowhere."
  [file]
  (when (and (not= system-library (str (:ns file))) ; the library's own code defines it
             (some #(and (symbol? %) (names? file % system-library "part")) (tree-seq coll? seq (:forms file))))
    [(str "unpacking " (:ns file))
     (sub/->InstanceValue :fukan.common.vocab.code.resource/Unpacking (str (:ns file)) nil
                          {:val/in (str (:ns file))} [] false)]))

(defn- file-roots [file]
  (concat (for [form (:forms file)
                :when (and (seq? form) (names? file (first form) library "Resource"))]
            (resource-root file form))
          (keep #(% file) [registry-root unpacking-root])))

(defn extract-roots
  "The resources defined under `paths`, the systems that hand them out and the code that takes them from
   one, as `{:roots [[id InstanceValue]…]}`: none for a project that does not use the library."
  [paths]
  {:roots (vec (for [f (mapcat source-files paths)
                     :when (some #(str/includes? (slurp f) %) [library system-library])
                     :let [file (or (read-file f)
                                    (throw (ex-info (str "the Resource producer could not read " f) {:unreadable (str f)})))]
                     root (file-roots file)]
                 root))})
