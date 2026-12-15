(ns lending.actors
  "Who acts, and the views each sees."
  (:require [lexicon.core :as lexicon]
            [lending.vocabulary :refer [vocabulary]]))

(def views
  (lexicon/views vocabulary
                 {:desk/copy [:copy/id :copy/status]
                  :reader/hold [:hold/id :hold/status]}))

(def Librarian
  '{:lexicon/actor :librarian
    :doc "Lends copies and reports them lost."
    ;; PLANTED word-unresolved: no view :desk/nothing
    :sees [:desk/copy :desk/nothing]})

(def Reader
  '{:lexicon/actor :patron
    :sees [:reader/hold]
    :assumes {:copy/return {:doc "Returns only a copy they borrowed." :holds [[?c :copy/borrower _]]}}})

(def actors [Librarian Reader])
