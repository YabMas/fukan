(ns lending.domain
  "The lending domain, assembled."
  (:require [lexicon.core :as lexicon]
            [lending.actors :as actors]
            [lending.copy :as copy]
            [lending.hold :as hold]
            [lending.patron :as patron]
            [lending.vocabulary :refer [vocabulary]]))

(def domain
  (lexicon/domain
   vocabulary
   {:behaviour [copy/behaviour hold/behaviour patron/behaviour]
    :actors    actors/actors
    :scenarios [copy/lent-and-returned]
    :views     actors/views
    :clock     :library/now}))
