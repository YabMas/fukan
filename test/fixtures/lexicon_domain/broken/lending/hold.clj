(ns lending.hold
  "A hold: a patron waiting for copies.")

(def Hold
  [:map
   [:hold/id :string]
   ;; PLANTED multiplicity-ill-formed: 0..1 on a reference to one says nothing
   [:hold/patron {:lexicon/ref :patron :lexicon/card [0 1]} :string]
   [:hold/status {:lexicon/lifecycle {:initial #{:waiting}
                                      :edges {:waiting #{:ready :cancelled}
                                              ;; PLANTED state-without-exit: :expired is no end, and nothing leaves it
                                              :ready #{:collected :cancelled :expired}}
                                      :terminal #{:collected :cancelled}}}
    [:enum :waiting :ready :collected :cancelled :expired]]
   [:hold/copies {:lexicon/ref :copy ;; PLANTED multiplicity-ill-formed: at least two is no bound a condition counts
                  :lexicon/card [2 :n] :lexicon/inverse [0 1]}
    [:set :string]]])

(def behaviour
  '{:lexicon/behaviour :hold
    :lexicon/queries
    [{:name hold/waits-for :doc "a waiting hold names the copy" :params [?h ?c]
      :where [[?h :hold/status :waiting] [?h :hold/copies ?c]]}]
    :lexicon/requirements
    [{:name hold/open :params [?h] :refusal :not-open
      :holds [[?h :hold/status ?s] [(contains? #{:waiting :ready} ?s)]]}]
    :lexicon/actions
    [{:name :hold/place
      :doc "A patron places a hold on copies."
      :by :patron
      :input [[:hold ?h [:mint :hold]] [:patron ?p [:ref :patron]] [:copies ?cs [:refs :copy]]]
      :effects [[:create ?h :hold {:hold/patron ?p :hold/status :waiting :hold/copies ?cs}]]
      :enacts {:command :place-hold}}
     {:name :hold/collect
      :doc "The patron collects a ready hold."
      :by :patron
      :input [[:hold ?h [:ref :hold]]]
      :moves {?h {:hold/status [:ready :collected]}}
      :enacts {:command :collect-hold}}
     {:name :hold/cancel
      :doc "The patron cancels a hold, waiting or ready."
      :by :patron
      :input [[:hold ?h [:ref :hold]]]
      :requires [(hold/open ?h)]
      :moves {?h {:hold/status [#{:waiting :ready} :cancelled]}}
      :enacts {:command :cancel-hold}}]
    :lexicon/consequences
    [{:name :hold/a-returned-copy-readies-a-hold
      :doc "A copy coming back readies a hold waiting for it."
      :when [:becomes ?c :copy/status :shelved]
      :where [(hold/waits-for ?h ?c)]
      :moves {?h {:hold/status [:waiting :ready]}}}]})
