(ns process-builder
  "Every way of constructing a ProcessBuilder, and the class's other uses, which start nothing."
  (:import [java.lang ProcessBuilder]))

(defn via-dot-constructor [] (.start (ProcessBuilder. ["ls"])))

(defn via-new [] (new ProcessBuilder ["ls"]))

(defn via-qualified-constructor [] (java.lang.ProcessBuilder. ["ls"]))

(defn via-method-value-constructor [] (ProcessBuilder/new ["ls"]))

(defn hints-a-builder [^ProcessBuilder pb] (.directory pb))

(defn tests-for-a-builder [x] (instance? ProcessBuilder x))
