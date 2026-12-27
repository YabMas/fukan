(ns lending.patron
  "A patron, who may be barred from borrowing and let back.")

(def Patron
  [:map {:verdict/path [:patrons :*]}
   [:patron/id :string]
   [:patron/name {:verdict/path false :doc "read from the card catalogue, which the state does not hold"} :string]
   [:patron/barred? {:lexicon/lifecycle {:initial #{false} :edges {false #{true} true #{false}}}}
    [:enum false true]]
   [:patron/warned? {:optional true} :boolean]])

(def behaviour
  '{:lexicon/behaviour :patron
    :lexicon/actions
    [{:name :patron/bar
      :doc "The librarian bars a patron from borrowing."
      :by :librarian
      :input [[:patron ?p [:ref :patron]]]
      :moves {?p {:patron/barred? [false true]}}
      :enacts {:command :bar}}
     {:name :patron/lift-bar
      :doc "The librarian lets a barred patron borrow again."
      :by :librarian
      :input [[:patron ?p [:ref :patron]]]
      :moves {?p {:patron/barred? [true false]}}
      :enacts {:command :lift-bar}}]
    :lexicon/consequences
    [{:name :patron/a-lifted-bar-warns
      :doc "A patron let back is warned."
      :when [:becomes ?p :patron/barred? false]
      :then [[:set ?p :patron/warned? true]]}]})
