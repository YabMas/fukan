(ns lending.copy
  "A copy of a book: on the shelf, lent, or lost — and what may be done with one.")

(def Copy
  [:map {:verdict/path [:copies :*]}
   [:copy/id :string]
   [:copy/status {:lexicon/lifecycle {:initial #{:shelved}
                                      :edges {:shelved #{:lent :lost} :lent #{:shelved :lost}}
                                      :terminal #{:lost}}}
    [:enum :shelved :lent :lost]]
   [:copy/borrower {:lexicon/ref :patron :optional true :verdict/path [:lent-to]} :string]
   [:copy/due {:optional true} :int]])

(def behaviour
  '{:lexicon/behaviour :copy
    :lexicon/doc "A copy moves between the shelf and a borrower."
    :lexicon/queries
    [{:name copy/lent-to :params [?c ?p] :where [[?c :copy/borrower ?p]]}]
    :lexicon/requirements
    [{:name copy/on-the-shelf :doc "It is on the shelf." :params [?c] :refusal :not-shelved
      :holds [[?c :copy/status :shelved]]}
     {:name copy/lent :doc "It is lent." :params [?c] :refusal :not-lent
      :holds [[?c :copy/status :lent]]}
     {:name copy/lendable :doc "It may be lent." :params [?c] :all [copy/on-the-shelf]}]
    :lexicon/actions
    [{:name :copy/lend
      :doc "The librarian lends a copy on the shelf to a patron."
      :by :librarian
      :input [[:copy ?c [:ref :copy]] [:patron ?p [:ref :patron]]]
      :requires [(copy/lendable ?c)]
      :moves {?c {:copy/status [:shelved :lent]}}
      :effects [[:set ?c :copy/borrower ?p]]
      :enacts {:command :lend}}
     {:name :copy/return
      :doc "A patron brings a lent copy back."
      :by #{:patron :librarian}
      :input [[:copy ?c [:ref :copy]]]
      :requires [(copy/lent ?c)]
      :moves {?c {:copy/status [:lent :shelved]}}
      :effects [[:retract ?c :copy/borrower]]
      :enacts {:command :return}}
     {:name :copy/report-lost
      :doc "The librarian reports a copy lost, from wherever it was."
      :by :librarian
      :input [[:copy ?c [:ref :copy]]]
      :where [[?c :copy/status ?s]]
      :cases [{:case "it was on the shelf" :where [[?c :copy/status :shelved]]
               :moves {?c {:copy/status [:shelved :lost]}}}
              {:case "it was lent" :where [(copy/lent-to ?c ?p)]
               :moves {?c {:copy/status [:lent :lost]}}}]
      :enacts {:command :report-lost}}]
    :lexicon/obligations
    [{:name :copy/owes-returning
      :doc "A patron owes back every copy they borrowed."
      :actor :patron
      :whenever [[?c :copy/status :lent]]
      :owes [[:copy/return {:copy ?c}]]}]
    :lexicon/invariants
    [{:name :copy/lent-iff-borrowed :system :borrower-without-loan
      :doc "A copy has a borrower exactly while it is lent."
      :about [?c :copy]
      :violation [(or (and [?c :copy/status :lent] [(missing? ?c :copy/borrower)])
                      (and [?c :copy/borrower _] (not [?c :copy/status :lent])))]}]})

(def lent-and-returned
  '{:lexicon/scenario "a copy is lent and comes back"
    :steps [[:copy/lend {:copy "c1" :patron "p1"}]
            [:time/passes {:by 3}]
            [:copy/return {:copy "c1"}]]
    :then [[["c1" :copy/status :shelved]]]})
