(ns fixtures.spawn.commented
  "Nothing here runs a process: the starts are commented out, and one definition names Runtime
   while another calls an `.exec` of something else."
  (:require [babashka.process :as p])
  (:import (java.lang ProcessBuilder)))

(def processors (delay (.availableProcessors (Runtime/getRuntime))))
(def ran (delay (fn [job] (.exec job "x"))))

(comment
  (p/shell "true")
  (def later (ProcessBuilder. ["true"])))
