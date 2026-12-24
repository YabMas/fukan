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
