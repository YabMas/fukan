(ns tasks.lexicon
  "Lexicon's and verdict's own tests, run from fukan's root: `clojure -M:lexicon`.

   The two are deps roots of their own (`lexicon/`, `lexicon/verdict/`), because a consumer loads
   them without fukan and under babashka, so fukan's test classpath is not the one to test them on.
   Each suite runs in its own root, on JVM Clojure against both Mallis it supports, and on
   babashka."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]))

(def suites
  "`[directory command]` for every run."
  (for [dir     ["lexicon" "lexicon/verdict"]
        command [["clojure" "-M:test"] ["clojure" "-M:malli-new:test"] ["bb" "test"]]]
    [dir command]))

(defn- run
  "Run `command` in `dir`, printing what it prints, and answer its exit code."
  [[dir command]]
  (println (str "\n== " dir " · " (str/join " " command)))
  (.waitFor (.start (doto (ProcessBuilder. ^java.util.List command)
                      (.directory (io/file dir))
                      (.inheritIO)))))

(defn -main
  "Run every suite, and exit non-zero naming those that failed."
  [& _]
  (let [failed (vec (remove (comp zero? run) suites))]
    (doseq [[dir command] failed]
      (println (str "FAILED: " dir " · " (str/join " " command))))
    (shutdown-agents)
    (System/exit (if (seq failed) 1 0))))
