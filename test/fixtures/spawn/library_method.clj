(ns fixtures.spawn.library-method
  "A method on a multimethod that is no function of the project, so the method is no node."
  (:require [babashka.process :as p]))

(defmethod print-method ::thing [_ _] (p/shell "true"))
