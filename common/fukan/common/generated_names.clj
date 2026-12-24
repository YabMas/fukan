(ns fukan.common.generated-names
  "The names a READER makes up. Reading `#(pos? %)` gives `(fn* [p1__4711#] (pos? p1__4711#))`, and a
   syntax-quote gensym `x#` gives `x__4711__auto__`, numbered from one counter for the whole
   process — Clojure's, tools.reader's and clj-kondo's readers alike. So one text read after a
   different amount of other reading is a different form, and whatever the model holds of a form it
   read (a digest, a value's text, which is its identity) is taken with the numbers out.

   Its own namespace because both halves of the plugin need it and neither owns it: the type dialect
   (`fukan.common.typing.malli`) and the source digests (`fukan.common.extraction.core`)."
  (:require [clojure.string :as str]))

(defn unnumbered
  "`printed` with the numbers the reader gave its generated symbols taken out: a `#(…)` argument
   (`p1__4711#`, `rest__4711#`) and a syntax-quote gensym (`x__4711__auto__`;
   `p1__4711__4712__auto__` for the one inside the other). The arguments of one literal stay
   distinct by their position, and a literal cannot hold another. Two syntax-quotes in one text that
   each write `x#` print the same name."
  [^String printed]
  (-> printed
      (str/replace #"(?:__\d+)+#" "__#")
      (str/replace #"(?:__\d+)+__auto__" "__auto__")))

(defn unnumbered-symbol
  "The symbol `s` with a reader's number taken out of its name (`unnumbered`)."
  [s]
  (symbol (namespace s) (unnumbered (name s))))

(defn- inside
  "The forms directly inside `form`; nil for one that holds none."
  [form]
  (cond
    (or (reader-conditional? form) (tagged-literal? form)) [(:form form)]
    (coll? form)                                           (seq form)))

(defn- numbered?
  "Does `form` hold a generated symbol, at any depth?"
  [form]
  (boolean (some #(and (symbol? %) (not= % (unnumbered-symbol %)))
                 (tree-seq inside inside form))))

(deftype ^:private Spelled [text])

(defmethod print-method Spelled [^Spelled x ^java.io.Writer w]
  (.write w ^String (.-text x)))

(defn printed
  "`form` as `pr-str` prints it, saying the same whatever numbers the reader gave its generated
   symbols: the numbers are out (`unnumbered`), and so is the ORDER they give a collection. A set,
   or a map past the size that keeps its written order, prints by the hashes of its elements or
   keys; where those hold a generated symbol the hashes move with the number, so such a collection
   is spelled in the order of its elements' own texts instead. It is spelled, never rebuilt, so
   elements alike but for their numbers are all still there. `pr-str` prints everything else, in
   the order it has and under the printer's own settings."
  [form]
  (letfn [(text [x] (unnumbered (pr-str (ordered x))))
          (ordered [x]
            (cond
              (not (numbered? x))     x
              (tagged-literal? x)     (tagged-literal (:tag x) (ordered (:form x)))
              (reader-conditional? x) (reader-conditional (ordered (:form x)) (:splicing? x))
              (set? x)                (->Spelled (str "#{" (str/join " " (sort (map text x))) "}"))
              (and (instance? clojure.lang.PersistentHashMap x) (some numbered? (keys x)))
              (->Spelled (str "{" (str/join ", " (sort (for [[k v] x] (str (text k) " " (text v))))) "}"))
              (instance? clojure.lang.PersistentHashMap x)
              (reduce-kv (fn [m k v] (assoc m k (ordered v))) x x)
              (map? x)                (apply array-map (mapcat (fn [[k v]] [(ordered k) (ordered v)]) x))
              (vector? x)             (mapv ordered x)
              (seq? x)                (apply list (map ordered x))
              :else                   x))]
    (let [as-is (pr-str form)]
      ;; Most forms hold no generated symbol, and their print says so without a walk.
      (if (= as-is (unnumbered as-is)) as-is (text form)))))
