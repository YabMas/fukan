(ns lending.vocabulary
  "The BROKEN twin of the good lending fixture: each domain law has one break planted in it, named
   where it is planted (`;; PLANTED`). Read as forms by the domain producer's tests; never loaded."
  (:require [lexicon.core :as lexicon]
            [lending.copy :as copy]
            [lending.hold :as hold]
            [lending.patron :as patron]))

(def Library
  [:map
   [:library/id :string]
   [:library/now {:doc "the time now"} :int]])


(def vocabulary
  (lexicon/vocabulary [Library patron/Patron copy/Copy hold/Hold] {:name :lending}))
