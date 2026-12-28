(ns lexicon.condition-cases
  "What the condition language means, as cases an engine is held to: a small world, a condition over it,
   and the rows it answers or the reason it is refused. Data and nothing else; each engine's own tests
   turn the world into facts it can hold and run every case.

   A world is `{kind {id {attribute value}}}`. `refs` says which attributes name an entity, and of what
   kind; `sorts` which kinds are kinds of another. In `:rows` an entity is `[kind id]`, for the
   variables `:entities` gives a kind.")

(def refs {:box/holds :item, :item/next :item})

(def sorts {:item nil, :box nil, :gift :item})

(def world
  "Three items in a chain, one with no rank and no next; a box with the id of an item; and a gift, which
   is an item by its sort."
  {:item {"i1" {:item/id "i1" :item/name "b"  :item/state :open :item/rank 1 :item/next "i2" :item/good true}
          "i2" {:item/id "i2" :item/name "aa" :item/state :done :item/next "i3" :item/tags #{:red :big}}
          "i3" {:item/id "i3" :item/name "c"  :item/state :open :item/rank 3 :item/tags #{:red}}}
   :box  {"i1" {:box/id "i1" :box/holds "i1" :box/label "b" :box/size 2}
          "b2" {:box/id "b2" :box/holds "i3" :box/label "C" :box/size 3}}
   :gift {"g1" {:gift/id "g1" :gift/wrap "red paper"}}})

(def i1 [:item "i1"]) (def i2 [:item "i2"]) (def i3 [:item "i3"])

(def cases
  "`{:case name :says what it settles :find [?v ..] :where [clause ..]}`, with `:rules` and `:entities
   {?v kind}` where it has them and `:given {?v value}` for what is handed in, and `:rows` or
   `:refused`."
  [;; patterns
   {:case :pattern :says "A pattern finds the facts it matches."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/state :open]] :rows #{[i1] [i3]}}
   {:case :no-fact :says "An attribute an entity lacks is no fact of it."
    :find '[?x ?r] :entities '{?x :item} :where '[[?x :item/rank ?r]] :rows #{[i1 1] [i3 3]}}
   {:case :collection :says "A collection is a fact per element."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/tags :red]] :rows #{[i2] [i3]}}
   {:case :reference :says "A reference is followed by naming its value as an entity."
    :find '[?b ?n] :entities '{?b :box} :where '[[?b :box/holds ?x] [?x :item/name ?n]]
    :rows #{[[:box "i1"] "b"] [[:box "b2"] "c"]}}
   {:case :two-kinds :says "Entities of two kinds are never the same, though their ids are."
    :find '[?x ?b] :entities '{?x :item ?b :box} :where '[[?b :box/size _] [?x :item/name _] [(= ?x ?b)]] :rows #{}}
   {:case :two-kinds-differ :says "So they always differ."
    :find '[?x ?b] :entities '{?x :item ?b :box} :where '[[?b :box/label "b"] [?x :item/name "b"] [(not= ?x ?b)]]
    :rows #{[i1 [:box "i1"]]}}
   {:case :entity-by-id :says "An id in an entity's place names the entity of the attribute's kind."
    :find '[?n] :where '[["i2" :item/name ?n]] :rows #{["aa"]}}
   {:case :variable-attribute :says "An attribute is written, never a variable."
    :find '[?a] :where '[[?x ?a 1]] :refused :no-such-form}
   {:case :short-pattern :says "A pattern says something of its value, if only `_`."
    :find '[?x] :where '[[?x :item/rank]] :refused :malformed}

   ;; order says nothing
   {:case :test-first :says "A test may stand before what binds it."
    :find '[?x] :entities '{?x :item} :where '[[(= ?n "c")] [?x :item/name ?n]] :rows #{[i3]}}
   {:case :not-first :says "So may a negation."
    :find '[?x] :entities '{?x :item} :where '[(not [?x :item/rank 1]) [?x :item/name _]] :rows #{[i2] [i3]}}
   {:case :not-join-first :says "And one that names what it shares."
    :find '[?x] :entities '{?x :item} :where '[(not-join [?x] [?x :item/rank ?r]) [?x :item/name _]] :rows #{[i2]}}
   {:case :value-first :says "And a computed value."
    :find '[?m] :where '[[(inc ?r) ?m] [?x :item/rank ?r]] :rows #{[2] [4]}}
   {:case :unbound-test :says "A test of what nothing binds is refused, never false."
    :find '[?x] :where '[[?x :item/name _] [(< ?q 3)]] :refused :unbound}
   {:case :unbound-find :says "What a negation alone names is not found."
    :find '[?r] :where '[[?x :item/name _] (not [?x :item/rank ?r])] :refused :unbound}

   ;; comparing
   {:case :texts-alphabetical :says "Texts compare alphabetically, not by length."
    :find '[?a ?b] :where '[[?x :item/name ?a] [?y :item/name ?b] [(< ?a ?b)]] :rows #{["aa" "b"] ["aa" "c"] ["b" "c"]}}
   {:case :capitals-first :says "Character by character, so capitals come before small letters."
    :find '[?a ?b] :where '[[?x :box/label ?a] [?y :item/name ?b] [(< ?a ?b)] [(not= ?b "aa")]] :rows #{["b" "c"] ["C" "b"] ["C" "c"]}}
   {:case :keywords-alphabetical :says "Keywords compare as their texts do."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/state ?s] [(< ?s :open)]] :rows #{[i2]}}
   {:case :written-number :says "One that is written out is met as any other."
    :find '[?x] :where '[[?x :item/name ?n] [(< ?n 3)]] :refused :unlike}
   {:case :numbers :says "Numbers compare by size."
    :find '[?x ?b] :entities '{?x :item ?b :box} :where '[[?x :item/rank ?r] [?b :box/size ?s] [(>= ?r ?s)]]
    :rows #{[i3 [:box "i1"]] [i3 [:box "b2"]]}}
   {:case :number-with-text :says "A number and a text have no order between them."
    :find '[?x] :where '[[?x :item/rank ?r] [(< ?r "zz")]] :refused :unlike}
   {:case :entities-ordered-once :says "Of two entities, one comes first: a pair is taken once."
    :find '[?s] :where '[[?x :item/tags ?s] [?y :item/tags ?s] [(< ?x ?y)]] :rows #{[:red]}}
   {:case :equal-numbers-and-texts :says "A number is never the text that spells it."
    :find '[?x] :where '[[?x :item/rank "1"]] :rows #{}}
   {:case :keyword-is-no-text :says "A keyword is not the text that spells it."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/state "open"]] :rows #{}}
   {:case :booleans :says "True is a value like another."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/good true]] :rows #{[i1]}}
   {:case :one-of :says "A set may be written out."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/name ?n] [(contains? #{"b" "c" "d"} ?n)]] :rows #{[i1] [i3]}}
   {:case :begins :says "A text is asked what it begins with."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/name ?n] [(clojure.string/starts-with? ?n "a")]] :rows #{[i2]}}

   ;; negation
   {:case :not-own-variable :says "A variable nothing else binds is the negation's own."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/name _] (not [?x :item/rank ?r])] :rows #{[i2]}}
   {:case :not-blank :says "As `_` is."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/name _] (not [?x :item/rank _])] :rows #{[i2]}}
   {:case :not-shared-variable :says "One something else binds is shared, wherever that stands."
    :find '[?x ?s] :entities '{?x :item} :where '[[?x :item/name _] (not [?x :item/rank ?s]) [_ :box/size ?s]]
    :rows #{[i1 2] [i1 3] [i2 2] [i2 3] [i3 2]}}
   {:case :not-several :says "Several clauses are denied together, not each."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/name _] (not [?x :item/state :open] [?x :item/rank 1])] :rows #{[i2] [i3]}}
   {:case :not-several-linked :says "With a variable of their own between them."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/name _] (not [?x :item/next ?y] [?y :item/rank _])] :rows #{[i1] [i3]}}
   {:case :not-join-hides :says "`not-join` keeps to itself every variable it does not name."
    :find '[?x ?r] :entities '{?x :item} :where '[[?x :item/rank ?r] (not-join [?x] [?x :item/next ?y] [?y :item/rank ?r])]
    :rows #{[i1 1] [i3 3]}}
   {:case :none-at-all :says "A negation that shares nothing says there is none at all."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/rank 1] (not [_ :box/size 9]) (not [_ :box/label "b"])] :rows #{}}
   {:case :none-at-all-named :says "Whatever its variable is called."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/rank 1] (not [?z :box/size 9])] :rows #{[i1]}}
   {:case :none-of-either :says "Alternatives inside it are no less about any at all."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/rank 1] (not (or [?z :box/size 9] [?z :box/label "z"]))] :rows #{[i1]}}
   {:case :not-join-given :says "A variable `not-join` shares is bound outside, though nothing inside binds it."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/rank ?r] (not-join [?r] [_ :box/size ?s] [(= ?s ?r)])] :rows #{[i1]}}
   {:case :not-a-test :says "A test is denied like anything else."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/rank ?r] (not [(= ?r 1)])] :rows #{[i3]}}
   {:case :not-not :says "What is not denied holds."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/name _] (not-join [?x] [?x :item/name _] (not [?x :item/rank _]))] :rows #{[i1] [i3]}}
   {:case :missing :says "`missing?` is a negation."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/name _] [(missing? ?x :item/tags)]] :rows #{[i1]}}

   ;; alternatives
   {:case :or :says "One branch is enough."
    :find '[?x] :entities '{?x :item} :where '[(or [?x :item/state :done] [?x :item/rank 1])] :rows #{[i1] [i2]}}
   {:case :or-with-and :says "A branch of several clauses is an `and`, and what only it names is its own."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/name _] (or [?x :item/rank 3] (and [?x :item/next ?y] [?y :item/rank _]))] :rows #{[i2] [i3]}}
   {:case :or-of-tests :says "A branch may only test, where something else binds."
    :find '[?x] :entities '{?x :item} :where '[(or [(= ?n "b")] [(= ?n "c")]) [?x :item/name ?n]] :rows #{[i1] [i3]}}
   {:case :or-join :says "`or-join` names what it shares."
    :find '[?x ?t] :entities '{?x :item}
    :where '[[?x :item/tags ?t] (or-join [?x] (and [?x :item/next ?t] [?t :item/rank 3]) [?x :item/rank 9])]
    :rows #{[i2 :red] [i2 :big]}}
   {:case :or-unbound :says "What only one branch binds is not found."
    :find '[?r] :where '[[?x :item/name _] (or [?x :item/rank ?r] [?x :item/state :done])] :refused :unbound}
   {:case :and-alone :says "Clauses side by side are already together: `and` is for a branch."
    :find '[?x] :where '[(and [?x :item/rank 1])] :refused :no-such-form}

   ;; sorts
   {:case :sort :says "An entity is of its sort."
    :find '[?x] :entities '{?x :box} :where '[(is ?x :box)] :rows #{[[:box "i1"]] [[:box "b2"]]}}
   {:case :sort-of-a-kind :says "And of the sort its own is a kind of."
    :find '[?x] :entities '{?x :gift} :where '[(is ?x :item) (not [?x :item/name _])] :rows #{[[:gift "g1"]]}}

   ;; rules
   {:case :rule :says "A rule is called with what it is asked about."
    :rules '[[(ranked ?x) [?x :item/rank _]]]
    :find '[?x] :entities '{?x :item} :where '[(ranked ?x)] :rows #{[i1] [i3]}}
   {:case :rule-denied :says "Its rows may be denied."
    :rules '[[(ranked ?x) [?x :item/rank _]]]
    :find '[?x] :entities '{?x :item} :where '[(not (ranked ?x)) [?x :item/name _]] :rows #{[i2]}}
   {:case :rule-alternatives :says "Definitions of one name are alternatives."
    :rules '[[(special ?x) [?x :item/rank 3]] [(special ?x) [?x :item/state :done]]]
    :find '[?x] :entities '{?x :item} :where '[(special ?x)] :rows #{[i2] [i3]}}
   {:case :rule-own-names :says "A rule's variables are its own, whatever its caller's are called."
    :rules '[[(leads ?y) [?y :item/next ?x] [?x :item/rank _]]]
    :find '[?x] :entities '{?x :item} :where '[[?x :item/name ?y] (leads ?x)] :rows #{[i2]}}
   {:case :rule-given :says "A parameter its body only tests is bound by the caller, before or after."
    :rules '[[(small ?r) [(< ?r 2)]]]
    :find '[?x] :entities '{?x :item} :where '[(small ?r) [?x :item/rank ?r]] :rows #{[i1]}}
   {:case :rule-given-nothing :says "A caller that does not is refused."
    :rules '[[(small ?r) [(< ?r 2)]]] :find '[?r] :where '[(small ?r)] :refused :unbound}
   {:case :rule-by-value :says "A value may be given."
    :rules '[[(in-state ?x ?s) [?x :item/state ?s]]]
    :find '[?x] :entities '{?x :item} :where '[(in-state ?x :done)] :rows #{[i2]}}
   {:case :closure :says "`r+` is one or more steps of `r`."
    :rules '[[(next-to ?a ?b) [?a :item/next ?b]]]
    :find '[?a ?b] :entities '{?a :item ?b :item} :where '[(next-to+ ?a ?b)] :rows #{[i1 i2] [i2 i3] [i1 i3]}}
   {:case :recursion :says "A rule may call itself."
    :rules '[[(to-ranked ?x) [?x :item/rank 3]] [(to-ranked ?x) [?x :item/next ?y] (to-ranked ?y)]]
    :find '[?x] :entities '{?x :item} :where '[(to-ranked ?x)] :rows #{[i1] [i2] [i3]}}
   {:case :recursion-given :says "And be given what it only tests."
    :rules '[[(within ?x ?m) [?x :item/rank ?r] [(<= ?r ?m)]] [(within ?x ?m) [?x :item/next ?y] (within ?y ?m)]]
    :find '[?x] :entities '{?x :item} :where '[[_ :box/size ?m] [?x :item/name _] (within ?x ?m)] :rows #{[i1] [i2]}}
   {:case :rule-of-tests :says "Each of its definitions may test instead of find."
    :rules '[[(end ?r) [(< ?r 2)]] [(end ?r) [(= ?r 3)]]]
    :find '[?r] :where '[(end ?r) [_ :item/rank ?r] (not (end 0) (end 2))] :rows #{[1] [3]}}
   {:case :count :says "A head counts the different values its other parameters come with."
    :rules '[[(tagged ?x (count ?t)) [?x :item/tags ?t]]]
    :find '[?x ?n] :entities '{?x :item} :where '[(tagged ?x ?n)] :rows #{[i2 2] [i3 1]}}
   {:case :circular :says "A rule that denies itself has no least answer."
    :rules '[[(odd ?x) [?x :item/name _] (not (odd ?x))]]
    :find '[?x] :where '[(odd ?x)] :refused :circular}
   {:case :no-such-rule :says "A rule nobody defines is refused, never empty."
    :find '[?x] :where '[[?x :item/name _] (rankd ?x)] :refused :no-such-rule}
   {:case :rule-arity :says "A rule takes what its head says."
    :rules '[[(ranked ?x) [?x :item/rank _]]]
    :find '[?x] :where '[[?x :item/name _] (ranked ?x 1)] :refused :arity}

   ;; computed values
   {:case :no-such-function :says "A function nobody defines is refused."
    :find '[?x] :where '[[?x :item/rank ?r] [(launch! ?r)]] :refused :no-such-function}
   {:case :value-compared :says "A computed value is compared with an output already bound."
    :find '[?b] :entities '{?b :box} :where '[[?x :item/rank ?r] [(inc ?r) ?s] [?b :box/size ?s]] :rows #{[[:box "i1"]]}}
   {:case :compare :says "`compare` says which of two comes first."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/name ?n] [(compare ?n "b") ?c] [(> ?c 0)]] :rows #{[i3]}}
   {:case :each :says "Each element of a collection, taken in turn."
    :find '[?t] :where '[[(identity #{:a :b}) [?t ...]]] :rows #{[:a] [:b]}}
   {:case :count-value :says "A text has as many as it has characters."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/name ?n] [(count ?n) ?c] [(= ?c 2)]] :rows #{[i2]}}
   {:case :count-collection :says "A collection as many as it holds, and nothing none."
    :given '{?v [1 1 2] ?w nil} :find '[?n ?m] :where '[[(count ?v) ?n] [(count ?w) ?m]] :rows #{[3 0]}}
   {:case :parts :says "A tuple is taken apart by place, and one of another length is no answer."
    :find '[?a ?b] :where '[[(identity #{[1 2] [3 4] [5]}) [?t ...]] [(identity ?t) [?a ?b]]] :rows #{[1 2] [3 4]}}
   {:case :get :says "A map is read by key, and a key it lacks is no answer."
    :given '{?m {:a 1}} :find '[?k ?v] :where '[[(identity #{:a :b}) [?k ...]] [(get ?m ?k) ?v]] :rows #{[:a 1]}}
   {:case :arithmetic :says "Numbers are added and taken away."
    :find '[?s ?d] :where '[["i3" :item/rank ?r] [(+ ?r 1 2) ?s] [(- ?r 1) ?d]] :rows #{[6 2]}}
   {:case :arithmetic-on-text :says "And nothing else is."
    :given '{?t "a"} :find '[?s] :where '[[(+ ?t 1) ?s]] :refused :unlike}
   {:case :up-to :says "At most and at least take the value itself in."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/rank ?r] [(<= ?r 1)] [(>= ?r 1)]] :rows #{[i1]}}
   {:case :str :says "Texts are put together."
    :find '[?s] :where '[["i1" :item/name ?n] [(str "item " ?n) ?s]] :rows #{["item b"]}}
   {:case :prefixes :says "What a text begins with, up to each place it is parted, and the whole of it."
    :find '[?p] :where '[["g1" :gift/wrap ?w] [(prefixes ?w "p") [?p ...]]] :rows #{["red "] ["red pa"] ["red paper"]}}
   {:case :prefixes-of-one :says "A text that is parted nowhere has only itself, and one that begins with what parts it, nothing before that."
    :find '[?n ?p] :where '[[_ :item/name ?n] [(prefixes ?n "a") [?p ...]]] :rows #{["b" "b"] ["c" "c"] ["aa" ""] ["aa" "a"] ["aa" "aa"]}}
   {:case :re-seq :says "What a pattern matches in a text, each as a text whatever groups the pattern has."
    :find '[?m] :where '[["g1" :gift/wrap ?w] [(re-seq "(p|r)[a-z]" ?w) [?m ...]]] :rows #{["re"] ["pa"] ["pe"]}}
   {:case :collection-held :says "What a function finds several of may be held as one, and counted."
    :find '[?m ?n] :where '[["g1" :gift/wrap ?w] [(re-seq "p" ?w) ?ms] [(count ?ms) ?m] [(prefixes ?w "p") ?ps] [(count ?ps) ?n]]
    :rows #{[2 3]}}
   {:case :value-denied :says "What a function finds may be denied."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/name ?n] (not [(count ?n) 1]) (not [(prefixes ?n "b") [?n ...]] [(count ?n) 0])] :rows #{[i2]}}
   {:case :computed-from-itself :says "A value found from the variable it is given to is compared with it."
    :find '[?x] :entities '{?x :item} :where '[[?x :item/name ?n] [(prefixes ?n "a") [?n ...]] (not-join [?n] [(str ?n "a") ?n] [_ :item/name ?n])]
    :rows #{[i1] [i2] [i3]}}
   {:case :computed-by-a-rule :says "A rule may compute from what it is given."
    :rules '[[(longer ?a ?b) [(count ?a) ?m] [(count ?b) ?n] [(> ?m ?n)]]]
    :find '[?x] :entities '{?x :item} :where '[[?x :item/name ?a] ["i1" :item/name ?b] (longer ?a ?b)] :rows #{[i2]}}
   {:case :not-computed-by-a-rule :says "And be denied."
    :rules '[[(longer ?a ?b) [(count ?a) ?m] [(count ?b) ?n] [(> ?m ?n)]]]
    :find '[?x] :entities '{?x :item} :where '[[?x :item/name ?a] ["i1" :item/name ?b] (not (longer ?a ?b))] :rows #{[i1] [i3]}}
   {:case :computes-itself :says "A rule computes nothing from its own rows, which would have no end."
    :rules '[[(more ?n) [_ :item/rank ?n]] [(more ?n) (more ?m) [(inc ?m) ?n]]]
    :find '[?n] :where '[(more ?n)] :refused :circular}

   ;; tests of a value, and of nothing
   {:case :nothing-given :says "What is handed in may be nothing, which is asked for and never compared."
    :given '{?n nil} :find '[?x] :entities '{?x :item} :where '[[?x :item/rank 1] (or [(nil? ?n)] [(> ?n 0)])] :rows #{[i1]}}
   {:case :nothing-is-below-nothing :says "A comparison with nothing is false."
    :given '{?n nil} :find '[?x] :where '[[?x :item/rank ?r] [(< ?n ?r)]] :rows #{}}
   {:case :something-given :says "Or something."
    :given '{?n 5} :find '[?x] :entities '{?x :item} :where '[[?x :item/rank 1] [(some? ?n)]] :rows #{[i1]}}
   {:case :truth :says "A truth handed in is asked of as one."
    :given '{?t true ?f false} :find '[?x] :entities '{?x :item} :where '[[?x :item/rank 1] [(true? ?t)] [(false? ?f)] (not [(true? ?f)])] :rows #{[i1]}}
   {:case :of-a-text :says "A text is asked what it holds and how it ends."
    :find '[?w] :where '[["g1" :gift/wrap ?w] [(string? ?w)] [(includes? ?w "d p")] [(ends-with? ?w "paper")] (not [(blank? ?w)])] :rows #{["red paper"]}}
   {:case :of-a-collection :says "A collection is asked what it holds."
    :given '{?c #{"b"} ?e []} :find '[?x] :entities '{?x :item} :where '[[?x :item/name ?n] [(contains? ?c ?n)] [(empty? ?e)] (not [(empty? ?c)])] :rows #{[i1]}}
   {:case :cyclic :says "Pairs may lead round."
    :given '{?round [[1 2] [2 1]] ?on [[1 2] [2 3]]} :find '[?x] :entities '{?x :item}
    :where '[[?x :item/rank 1] [(cyclic? ?round)] (not [(cyclic? ?on)])] :rows #{[i1]}}])
