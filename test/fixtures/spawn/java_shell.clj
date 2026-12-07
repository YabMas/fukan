(ns java-shell
  "A process start through clojure.java.shell."
  (:require [clojure.java.shell :as shell]))

(defn via-java-shell [] (shell/sh "ls"))
