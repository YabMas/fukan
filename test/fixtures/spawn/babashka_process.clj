(ns babashka-process
  "Process starts through babashka.process, each under an alias the classifier resolves."
  (:require [babashka.process :as p :refer [shell]]))

(defn via-process [] (p/process "ls"))

(defn via-shell [] (shell "ls"))

(defn via-sh [] (p/sh "ls"))

(defn via-exec [] (p/exec "ls"))

(defn builds-a-command [] (p/tokenize "ls -la"))
