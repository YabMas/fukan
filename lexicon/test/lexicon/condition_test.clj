(ns lexicon.condition-test
  "The reader of the condition language: what it refuses and where, and the normal form it answers.
   What the forms mean is each engine's to show, over `lexicon.condition-cases`."
  (:require
   [clojure.test :refer [deftest is testing]]
   [lexicon.condition :as c]
   [lexicon.condition-cases :as cases]))

(defn- read-case [{:keys [where find rules given]}]
  (let [rs (c/check-rules (or rules []))
        r (c/check where {:rules (:rules rs) :find find :given (keys given)})]
    (assoc r :problems (into (:problems rs) (:problems r)) :rules (:rules rs))))

(def ^:private met-while-asked "Refused by what the world holds, which no reader sees." #{:unlike})

(deftest every-case-reads-as-it-says
  (doseq [{:keys [refused] :as case} cases/cases]
    (testing (str (:case case) ": " (:says case))
      (is (= (if (or (nil? refused) (met-while-asked refused)) [] [refused])
             (distinct (map :refused (:problems (read-case case)))))))))

(deftest a-normal-form-is-its-own
  (doseq [{:keys [refused find given] :as case} cases/cases :when (nil? refused)
          :let [{:keys [clauses rules]} (read-case case)]]
    (testing (:case case)
      (is (= clauses (:clauses (c/check clauses {:rules rules :find find :given (keys given)}))))
      (is (every? #{:pattern :is :test :value :not :not-join :or-join :call} (map c/form (c/every-clause clauses)))))))

(deftest every-form-function-and-refusal-is-shown
  (let [all (mapcat (fn [{:keys [where rules]}] (cons where (map rest rules))) cases/cases)]
    (is (= (set (map :form c/forms)) (set (keep c/form (mapcat c/every-clause all)))))
    (is (empty? (remove (into #{} (mapcat (comp :functions c/words)) all) (keys c/functions))))
    (is (= (disj (set (keys c/refusals)) :unsupported) (set (keep :refused cases/cases)))
        "what an engine does not evaluate is its own to show")))

(deftest clauses-stand-after-what-binds-them
  (is (= '[[?x :a/n ?n] (not [?x :a/r 1]) [(= ?n 2)]]
         (:clauses (c/check '[(not [?x :a/r 1]) [(= ?n 2)] [?x :a/n ?n]]))))
  (testing "and otherwise as written"
    (is (= '[[?x :a/n _] [?y :a/n _] (not [?x :a/r ?y])] (:clauses (c/check '[[?x :a/n _] [?y :a/n _] (not [?x :a/r ?y])]))))))

(deftest a-negation-says-what-it-shares
  (is (= '[[?x :a/n ?n] (not-join [?x] [?x :a/p ?y] [?y :a/r ?r])]
         (:clauses (c/check '[[?x :a/n ?n] (not [?x :a/p ?y] [?y :a/r ?r])]))))
  (is (= '[[?x :a/n ?n] (not-join [] [_ :a/p _])] (:clauses (c/check '[[?x :a/n ?n] (not [_ :a/p _])]))) "or that it is of the whole world")
  (is (= '[(not ["x" :a/p _])] (:clauses (c/check '[(not ["x" :a/p _])]))) "which one about a given entity is not"))

(deftest a-problem-says-where
  (is (= [{:refused :unbound :clause '[(< ?q 3)] :at [] :says "nothing binds ?q"}]
         (:problems (c/check '[[?x :a/n _] [(< ?q 3)]]))))
  (is (= [1 0 1] (:at (first (:problems (c/check '[[?x :a/n _] (or (and [?x :a/n 1] [(nope ?x)]) [?x :a/n 2])]))))))
  (testing "in the words of whoever wrote the clause, where it was made from another"
    (is (= '(two-steps ?x) (:clause (first (:problems (c/check [(with-meta '[(nope 1)] {::c/written '(two-steps ?x)})])))))))
  (testing "and of a rule, which"
    (is (= ['bad] (map :rule (:problems (c/check-rules '[[(good ?x) [?x :a/n _]] [(bad ?x) [(nope ?x)]]])))))))

(deftest what-a-rule-must-be-given
  (let [{:keys [rules problems]} (c/check-rules '[[(small ?r) [(< ?r 2)]] [(smaller ?x ?r) (small ?r) [?x :a/n _]]])]
    (is (= [] problems))
    (is (= {'small #{0} 'smaller #{1}} (update-vals rules :needs)))))

(deftest walks
  (let [cs '[[?x :a/n ?n] (not [?x :a/r ?r] (big ?r)) (or-join [?x] (and [?x :a/s 1] (is ?x thing)) [(missing? ?x :a/t)])]]
    (is (= '{:attributes #{:a/n :a/r :a/s :a/t} :calls #{big} :sorts #{thing} :functions #{}} (c/words cs)))
    (is (= '[?x ?n ?r] (c/variables cs)))
    (is (= cs (c/rewrite identity cs)))
    (is (= '[(not (big ?r))] (c/rewrite #(if (= :call (c/form %)) (list 'big (second %)) %) '[(not (huge ?r))])))))

(deftest a-rule-is-asked-with-a-call-and-nothing-else
  (let [rule  '[(near ?a ?b) [?a :item/next ?b]]
        told  #(mapv (juxt :refused :says) (:problems %))]
    (doseq [[written says] '{[(near ?x ?y)]          "near is a rule, which is called: (near ?x ?y)"
                             [(some.where/near ?x ?y)] "near is a rule, which is called: (near ?x ?y)"
                             [(near+ ?x ?y)]         "near+ is a rule, which is called: (near+ ?x ?y)"
                             [(nearby ?x ?y)]        "no function is named nearby"}]
      (is (= [[:no-such-function says]]
             (told (c/check ['[?x :item/id _] '[?y :item/id _] written] {:rules (:rules (c/check-rules [rule]))})))
          "in a condition")
      (is (= [[:no-such-function says]]
             (told (c/check-rules [rule ['(far ?x ?y) '[?x :item/id _] '[?y :item/id _] written]])))
          "and in a rule"))))
