(ns fixtures.spawn.value-builder
  "A value holding a constructed ProcessBuilder, and nothing else that starts a process."
  (:import (java.lang ProcessBuilder)))

(def builder (delay (ProcessBuilder. ["true"])))
