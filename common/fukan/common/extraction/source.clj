(ns fukan.common.extraction.source
  "Source files as a producer of declarations reads them: which there are, the forms of one, and what a
   symbol in it names. A producer recognises a library's forms by what their head resolves to through
   the file's own `ns` form; nothing of the project is loaded."
  (:require [clojure.java.io :as io]
            [fukan.common.extraction.core :as extraction]))

(defn source-files
  "The Clojure source files under `root`, itself one or a directory."
  [root]
  (->> (file-seq (io/file root))
       (filter #(and (.isFile ^java.io.File %)
                     (re-find #"\.cljc?$" (.getName ^java.io.File %))))))

(defn- ns-form [forms]
  (some #(when (and (seq? %) (= 'ns (first %)) (symbol? (second %))) %) forms))

(defn- require-map
  "What the symbols of a file's `ns` form resolve to: `{:alias {a ns} :refer {sym ns}}`, from its
   `:require` libspecs. Prefix lists are not followed — a spelling long out of use, and missing
   one costs a declaration, never invents one."
  [ns-form]
  (let [specs (->> ns-form
                   (filter #(and (seq? %) (= :require (first %))))
                   (mapcat rest)
                   (filter #(and (vector? %) (symbol? (first %)))))]
    (reduce (fn [m [lib & opts]]
              (let [{:keys [as refer]} (apply hash-map (if (even? (count opts)) opts (butlast opts)))]
                (cond-> m
                  (symbol? as)        (assoc-in [:alias as] lib)
                  (sequential? refer) (update :refer into (map (fn [r] [r lib])) refer))))
            {:alias {} :refer {}}
            specs)))

(defn read-file
  "The source file `f` as `{:path :forms :ns :requires}`, or nil when it will not read or
   declares no namespace."
  [f]
  (when-let [forms (extraction/read-forms (str f))]
    (when-let [nsf (ns-form forms)]
      {:path (str f) :forms forms :ns (second nsf) :requires (require-map nsf)})))

(defn qualify
  "What symbol `sym` names in `file`, as `[namespace name]` strings: through an alias, a referred
   name, or the file's own namespace."
  [{:keys [requires ns]} sym]
  (when (symbol? sym)
    (if-let [a (namespace sym)]
      [(str (get (:alias requires) (symbol a) a)) (name sym)]
      [(str (get (:refer requires) sym ns)) (name sym)])))
