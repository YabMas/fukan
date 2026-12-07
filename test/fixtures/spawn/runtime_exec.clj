(ns runtime-exec
  "Runtime.exec, on a receiver whose class the calling function names — and an `.exec` whose
   receiver's class it does not, which the classifier cannot read and does not guess at."
  (:import [java.lang Runtime]))

(defn via-get-runtime [] (.exec (Runtime/getRuntime) "ls"))

(defn via-hinted-runtime [^Runtime rt] (.exec rt "ls"))

(defn counts-processors [] (.availableProcessors (Runtime/getRuntime)))

(defn execs-something-else [executor] (.exec executor "ls"))
