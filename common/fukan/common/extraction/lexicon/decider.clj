(ns fukan.common.extraction.lexicon.decider
  "The system a Lexicon domain is declared for, read as a DECIDER: which `defmethod` carries out
   the command an action `:enacts`.

   THE CONVENTION, and it is the domain's own data rather than anything configured: an action's
   `:enacts {:command c …}` says the action is carried out by the command map `{:command c …}`.
   Whatever takes that map and decides on it dispatches on its `:command`. So a command is
   REALIZED by a `defmethod` for `c` of any multimethod whose dispatch function reads `:command`
   off its last argument — written as the keyword itself (`(defmulti decide :command)`), as
   `(fn [_state command] (:command command))`, or as `#(:command %2)`. No multimethod is named; a
   project with two such multimethods realizes a command in either.

   Read from source, never loaded: the multimethods from the `defmulti` forms of the files under
   the paths (only a file whose text says `defmulti` is read), their methods from the Clojure
   extractor's own `Method` facts — so a realization is a reference to a node the code plane
   holds, and a method the extractor does not see realizes nothing."
  (:require [clojure.string :as str]
            [fukan.common.extraction.source :as source]))

(defn dispatch-key
  "The key the dispatch function `d` reads off its last argument, or nil: `K` for the keyword `K`,
   `(fn [… x] (K x))`, `(fn* [… x] (K x))` (what `#(K %2)` reads as)."
  [d]
  (cond
    (keyword? d) d
    (and (seq? d) ('#{fn fn*} (first d)))
    (let [[params & body] (if (symbol? (second d)) (nnext d) (next d))]
      (when (and (vector? params) (seq params) (= 1 (count body)))
        (let [b (first body)]
          (when (and (seq? b) (= 2 (count b)) (keyword? (first b)) (= (second b) (last params)))
            (first b)))))))

(defn- defmulti-dispatch
  "The dispatch function of the `(defmulti name doc? attr-map? dispatch-fn …)` form `f`."
  [f]
  (first (drop-while #(or (string? %) (map? %)) (nnext f))))

(defn multimethods
  "Every multimethod declared under `paths` that dispatches on a key: `{key #{\"ns/name\"}}`."
  [paths]
  (reduce (fn [m file]
            (reduce (fn [m form]
                      (if-let [k (when (and (seq? form) (= 'defmulti (first form)) (symbol? (second form)))
                                   (dispatch-key (defmulti-dispatch form)))]
                        (update m k (fnil conj #{}) (str (:ns file) "/" (name (second form))))
                        m))
                    m (:forms file)))
          {}
          (for [p paths
                f (source/source-files p)
                :when (str/includes? (slurp f) "defmulti")
                :let [file (source/read-file f)]
                :when file]
            file)))

(defn- method-parts
  "A `Method` id `\"ns/surface[dispatch]@impl-ns\"` as `[surface dispatch]`."
  [id]
  (let [open (str/index-of id "[") close (str/last-index-of id "]@")]
    (when (and open close (< open close))
      [(subs id 0 open) (subs id (inc open) close)])))

(defn methods-by
  "The `Method` ids among `code-roots`, as `{[surface dispatch] #{method-id}}` — the dispatch value
   spelled as clj-kondo spells it (`:lend`)."
  [code-roots]
  (reduce (fn [m [id iv]]
            (if-let [parts (when (= "Method" (name (:tag iv))) (method-parts id))]
              (update m parts (fnil conj #{}) id)
              m))
          {} code-roots))

(defn realizers
  "`(fn [command] #{method-id})`: the methods realizing a command — of a multimethod under `paths`
   dispatching on `:command`, for the command's value — among the `Method`s of `code-roots`."
  [paths code-roots]
  (let [surfaces (get (multimethods paths) :command)
        by       (methods-by code-roots)]
    (fn [c]
      (set (mapcat #(get by [% (pr-str c)]) surfaces)))))
