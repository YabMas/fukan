(ns fixtures.spawn.outside-functions
  "Process starts written in no function: in methods, in values, at the top level."
  (:require [babashka.process :as p])
  (:import (java.lang ProcessBuilder)))

(defmulti start! :how)

(defmethod start! :call [_] (p/process ["true"]))
(defmethod start! :construct [_] (.start (ProcessBuilder. ["true"])))
(defmethod start! :nothing [_] nil)

(def by-call (delay (p/shell "true")))

(defn quiet [] nil)

(comment (p/shell "true") (ProcessBuilder. ["true"]))
