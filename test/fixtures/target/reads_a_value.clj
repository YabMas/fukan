(ns reads-a-value
  "Uses `sample` without calling it: a constant read in a `def`, where no function is the caller."
  (:require [clojure.string]
            [sample]))

(def doubled (* 2 sample/gamma))
