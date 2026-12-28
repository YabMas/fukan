(ns lexicon.condition
  "The condition language: what a condition may say, what each form means, and a reader that
   checks one and puts it in normal form. Nothing here evaluates: an engine takes the normal form
   and answers it, over whatever it keeps its facts in, and the shared cases
   (`lexicon.condition-cases`) hold every engine to the meanings below.

   A condition is a vector of clauses, Datalog in Datomic's notation, read over a WORLD: a set of
   facts `[entity attribute value]`. It holds for a binding of its variables when every clause does,
   so the order clauses are written in says nothing. `forms` lists the clauses, `functions` what a
   test or a computed value may call.

   What holds of every form:

   - An entity is its kind and its id. Entities of two kinds are never the same, whatever their ids.
   - An attribute holding nil is no fact, and one holding a collection is one fact per element.
     A map is one value, read with `get`.
   - `:open` and \"open\" are two values. An engine whose store keeps no keywords turns one into text
     at its edge, in the facts and in the condition alike.
   - `_` is any value and binds nothing. A symbol starting with `?` is a variable; anything else in a
     term's place is a constant.
   - A variable is bound by a clause that finds it: a pattern, a sort, a computed value, a call, an
     alternative every branch of which binds it. A test and a negation bind nothing. A variable a
     test needs and nothing binds is refused (`:unbound`), never read as false.

   A rule is `[(name ?a ..) clause ..]`; several of one name are alternatives. A rule may call itself:
   its rows are the least set the definitions allow, so it may neither deny, count nor compute from its
   own rows: a value made of the last one has no end. A head may count, `(count ?v)`, per the head's
   other variables. A parameter no clause of the body binds must be bound where the rule is called."
  (:require [clojure.set :as set]
            [clojure.string :as str]))

;; ── the forms ───────────────────────────────────────────────────────────────

(def forms
  "Every form a clause may take: how it is written and what it means."
  [{:form :pattern  :written '[?e :kind/attribute ?v]
    :means "The entity has the attribute with the value."}
   {:form :is       :written '(is ?e sort)
    :means "The entity is of the sort, or of a sort that is a kind of it."}
   {:form :test     :written '[(f ?a ..)]
    :means "The test holds of its arguments, all of them bound elsewhere."}
   {:form :value    :written '[(f ?a ..) ?out]
    :means "The function's answer is ?out: bound to it, or compared with it when it is bound. `[?x ...]`
            in ?out's place takes each element in turn, `[?a ?b]` the parts of a tuple. No answer, no row."}
   {:form :missing  :written '[(missing? ?e :kind/attribute)]
    :means "The entity has no fact of the attribute. Read as `(not [?e :kind/attribute _])`."}
   {:form :not      :written '(not clause ..)
    :means "No binding makes all the clauses hold together. A variable the surroundings bind is
            theirs; any other is the negation's own. One that shares none says there is none at all."}
   {:form :not-join :written '(not-join [?x ..] clause ..)
    :means "`not`, with the shared variables named: any other is the negation's own, whatever its name."}
   {:form :or       :written '(or clause (and clause ..) ..)
    :means "One of the branches holds. Shared are the variables every branch binds and those the
            surroundings bind; any other is its branch's own."}
   {:form :or-join  :written '(or-join [?x ..] clause (and clause ..) ..)
    :means "`or`, with the shared variables named."}
   {:form :call     :written '(name ?a ..)
    :means "The arguments are a row of the rule. `name+` is the rows reached by one or more steps of a
            rule of two parameters, where no rule has that name itself."}])

(def functions
  "What a test or a computed value may call, by name: `:answers` a `:test` or a `:value`, `:takes`
   one domain per argument (`:any`, `:alike`, `:number`, `:text`, `:collection`; `[d]` as many as are
   given), and what it means. An argument outside its domain is refused where it is met (`:unlike`),
   except nil: a `:test` of nil is false and a `:value` of nil has no answer, but where the entry
   says otherwise. `:alike` values are two numbers, two texts, two keywords or two entities."
  {'=         {:answers :test  :takes [:any :any] :nil :value :means "The two are the same value, or the same entity."}
   'not=      {:answers :test  :takes [:any :any] :nil :value :means "They are not."}
   '<         {:answers :test  :takes [:alike :alike]
               :means "The first comes before the second: numbers by size, texts and keywords
                       alphabetically, character by character, entities in an order that is the
                       engine's own and the same throughout one answer."}
   '<=        {:answers :test  :takes [:alike :alike] :means "It comes before it, or is the same."}
   '>         {:answers :test  :takes [:alike :alike] :means "It comes after it."}
   '>=        {:answers :test  :takes [:alike :alike] :means "It comes after it, or is the same."}
   'compare   {:answers :value :takes [:alike :alike] :means "A number below, at or above zero, as the first comes before, is or comes after the second."}
   'contains? {:answers :test  :takes [:collection :any] :nil :value :means "The set holds the value."}
   'nil?      {:answers :test  :takes [:any] :nil :value :means "What was handed in is nothing."}
   'some?     {:answers :test  :takes [:any] :nil :value :means "It is something."}
   'true?     {:answers :test  :takes [:any] :means "It is true."}
   'false?    {:answers :test  :takes [:any] :means "It is false."}
   'string?   {:answers :test  :takes [:any] :means "It is a text."}
   'blank?    {:answers :test  :takes [:text] :means "The text holds nothing but white space."}
   'starts-with? {:answers :test :takes [:text :text] :means "The first text begins with the second."}
   'ends-with?   {:answers :test :takes [:text :text] :means "It ends with it."}
   'includes?    {:answers :test :takes [:text :text] :means "It holds it."}
   'empty?    {:answers :test  :takes [:collection] :nil :value :means "The collection holds nothing; so does nil."}
   'cyclic?   {:answers :test  :takes [:collection] :means "The pairs, read as steps from one to the other, lead back to where they started."}
   'count     {:answers :value :takes [:collection] :nil :value :means "How many a collection holds, or how many characters a text; of nil, 0."}
   'get       {:answers :value :takes [:any :any] :means "What a map holds under a key."}
   'identity  {:answers :value :takes [:any] :means "The value itself."}
   'str       {:answers :value :takes [[:any]] :nil :value :means "The arguments' texts, one after the other."}
   'prefixes  {:answers :value :takes [:text :text]
               :means "The first text, and what stands in it before each place it holds the second: of
                       \"a.b.c\" and \".\", \"a\", \"a.b\" and \"a.b.c\"."}
   're-seq    {:answers :value :takes [:text :text]
               :means "What the pattern, given first, matches in the text, from left to right, each as a
                       text. A pattern is written in what every engine reads alike: classes, groups,
                       alternatives and repetition, nothing that looks around or back."}
   '+         {:answers :value :takes [[:number]] :means "The sum."}
   '-         {:answers :value :takes [[:number]] :means "The first less the rest."}
   'inc       {:answers :value :takes [:number] :means "One more."}})

(def refusals
  "What the reader, or an engine, refuses a condition for."
  {:no-such-form     "it is none of the forms a clause may take"
   :malformed        "the form is not written that way"
   :no-such-function "no function has that name"
   :no-such-rule     "no rule has that name"
   :arity            "it is given the wrong number of arguments"
   :unbound          "a variable is needed and nothing binds it"
   :circular         "a rule denies, counts or computes from its own rows"
   :unlike           "two values are compared that have no common order, or a function is given a value it does not take"
   :unsupported      "the engine does not evaluate it"})

;; ── reading a clause ────────────────────────────────────────────────────────

(defn variable? "Whether term `t` is a variable." [t] (and (symbol? t) (str/starts-with? (name t) "?")))
(defn blank? "Whether term `t` is `_`." [t] (= '_ t))

(defn form
  "Which of `forms` clause `c` is, or nil for one that is none. The one place a clause's shape is
   looked at: a reader of clauses dispatches on this."
  [c]
  (cond
    (vector? c) (cond (seq? (first c)) (case (count c)
                                         1 (if (= 'missing? (ffirst c)) :missing :test)
                                         2 :value
                                         nil)
                      (and (= 3 (count c)) (keyword? (nth c 1))) :pattern)
    (and (seq? c) (symbol? (first c)))
    (case (first c)
      not :not, not-join :not-join, or :or, or-join :or-join, is :is, and nil
      :call)))

(defn branch
  "The clauses of one alternative: an `(and ..)`'s, else the clause itself."
  [c]
  (if (and (seq? c) (= 'and (first c))) (vec (rest c)) [c]))

(defn scopes
  "The conditions written inside clause `c`, each a vector of clauses: a negation's one, an
   alternative's one per branch, none for any other."
  [c]
  (case (form c)
    :not      [(vec (rest c))]
    :not-join [(vec (drop 2 c))]
    :or       (mapv branch (rest c))
    :or-join  (mapv branch (drop 2 c))
    []))

(defn- as-branch [old cs]
  (if (and (= 1 (count cs)) (not (and (seq? old) (= 'and (first old)))))
    (first cs)
    (with-meta (apply list 'and cs) (meta old))))

(defn with-scopes
  "Clause `c` with its `scopes` replaced by `ss`, one for one, its metadata kept."
  [c ss]
  (if (empty? (scopes c))
    c
    (let [[lead olds] (case (form c)
                        (:not :or)            [(take 1 c) (rest c)]
                        (:not-join :or-join)  [(take 2 c) (drop 2 c)])]
      (with-meta (apply list (concat lead (case (form c)
                                            (:not :not-join) (first ss)
                                            (:or :or-join)   (map as-branch olds ss))))
        (meta c)))))

(defn every-clause
  "Every clause of `clauses` and of the conditions inside them, outer before inner."
  [clauses]
  (mapcat (fn [c] (cons c (mapcat every-clause (scopes c)))) clauses))

(defn rewrite
  "`clauses` with `(f clause)` in each clause's place, inner clauses first."
  [f clauses]
  (mapv (fn [c] (f (with-scopes c (map #(rewrite f %) (scopes c))))) clauses))

(defn- call-parts
  "What a test or a computed value calls: `[name & arguments]`, the name without the
   `clojure.core`/`clojure.string` it may be written with."
  [c]
  (let [[f & args] (first c)]
    (cons (if (and (symbol? f) (contains? #{"clojure.core" "clojure.string"} (namespace f))) (symbol (name f)) f)
          args)))

(defn terms
  "The terms clause `c` itself holds, in order, none of what its `scopes` hold: a pattern's entity and
   value, a call's arguments, a `-join`'s variables. A collection is one term."
  [c]
  (case (form c)
    :pattern [(nth c 0) (nth c 2)]
    :is      [(second c)]
    :missing [(second (first c))]
    :test    (vec (rest (first c)))
    :value   (let [out (second c)] (into (vec (rest (first c))) (if (vector? out) (remove #{'...} out) [out])))
    (:not-join :or-join) (vec (second c))
    :call    (vec (rest c))
    []))

(defn variables
  "The variables of `clauses` their surroundings can see, in order of appearance: every one a clause
   holds, but of a `-join` only those it names."
  [clauses]
  (vec (distinct (mapcat (fn [c]
                           (concat (filter variable? (terms c))
                                   (when (#{:not :or} (form c)) (mapcat variables (scopes c)))))
                         clauses))))

(defn words
  "The words `clauses` name, inner clauses included: `{:attributes #{kw} :calls #{sym} :sorts #{sort}
   :functions #{sym}}`."
  [clauses]
  (reduce (fn [m c]
            (case (form c)
              :pattern (update m :attributes conj (nth c 1))
              :missing (update m :attributes conj (nth (first c) 2 nil))
              :is      (update m :sorts conj (nth c 2 nil))
              :call    (update m :calls conj (first c))
              (:test :value) (update m :functions conj (first (call-parts c)))
              m))
          {:attributes #{} :calls #{} :sorts #{} :functions #{}}
          (every-clause clauses)))

;; ── checking a clause's shape ───────────────────────────────────────────────

(defn written
  "Clause `c` as its author wrote it: itself, or the clause it was made from, where whoever made it
   left that as its metadata `::written`."
  [c]
  (::written (meta c) c))

(defn made-from
  "The clauses `made` in place of clause `c`, each at every depth saying so, for a problem of one to
   show the clause its author wrote (`written`). One that says already what it was made from keeps it."
  [c made]
  (rewrite #(if (and (coll? %) (not (::written (meta %)))) (vary-meta % assoc ::written (written c)) %) made))

(defn- problem [why c at says] {:refused why :clause (written c) :at at :says says})

(defn- closure-of
  "The rule `nm` is the closure of (`calls+` of `calls`), where `rules` has it and no rule is named `nm`."
  [rules nm]
  (let [s (str nm)
        base (when (str/ends-with? s "+") (symbol (subs s 0 (dec (count s)))))]
    (when (and base (not (contains? rules nm)) (contains? rules base)) base)))

(defn- function-problems [{:keys [functions rules]} c at]
  (let [[f & args] (call-parts c)
        {:keys [answers takes] :as known} (get functions f)
        many? (vector? (first takes))]
    (cond
      (nil? known) [(problem :no-such-function c at
                             (let [r (when (symbol? f) (symbol (name f)))]
                               (if (and r (or (contains? rules r) (closure-of rules r)))
                                 (str r " is a rule, which is called: " (pr-str (cons r args)))
                                 (str "no function is named " (pr-str f)))))]
      (not= answers (if (= :value (form c)) :value :test))
      [(problem :malformed c at (if (= :test answers)
                                  (str f " is a test, written [(" f " ..)]")
                                  (str f " computes a value, written [(" f " ..) ?out]")))]
      (and (not many?) (not= (count args) (count takes)))
      [(problem :arity c at (str f " takes " (count takes) " and is given " (count args)))]
      (some blank? args) [(problem :unbound c at (str "_ is given to " f ", which needs a value"))])))

(defn- shape-problems
  "What is wrong with how clause `c` alone is written."
  [{:keys [rules] :as ctx} c at]
  (let [vs?   #(and (vector? %) (every? variable? %))
        says  #(vector (problem :malformed c at %))
        inner (fn [k n] (when (empty? (drop n c)) (says (str k " holds no clause"))))]
    (case (form c)
      nil       (if (and (vector? c) (keyword? (second c)))
                  (says "a pattern is [entity attribute value], with _ for any value")
                  [(problem :no-such-form c at "no clause is written so")])
      :pattern  (when (coll? (nth c 0)) (says "a pattern's entity is a variable, _ or an id"))
      :is       (when-not (and (= 3 (count c)) (not (coll? (second c)))) (says "a sort is asked as (is ?e sort)"))
      :missing  (let [[_ e a :as call] (first c)]
                  (when-not (and (= 3 (count call)) (not (blank? e)) (keyword? a)) (says "written [(missing? ?e attribute)]")))
      (:test :value) (function-problems ctx c at)
      :not      (inner "not" 1)
      :or       (inner "or" 1)
      (:not-join :or-join) (if (vs? (second c)) (inner (first c) 2) (says (str (first c) " names its shared variables first, in a vector")))
      :call     (when rules
                  (let [nm (first c), base (closure-of rules nm), n (if base 2 (:arity (get rules nm)))]
                    (cond (and (nil? base) (not (contains? rules nm))) [(problem :no-such-rule c at (str "no rule is named " nm))]
                          (not= n (count (rest c))) [(problem :arity c at (str nm " takes " n " and is given " (count (rest c))))]))))))

;; ── binding: what a clause needs, what it finds ─────────────────────────────

(defn- asked-of-caller
  "The arguments call `c` must be given bound."
  [{:keys [rules]} c]
  (let [{:keys [needs]} (get rules (first c))]
    (keep-indexed (fn [i a] (when (contains? needs i) a)) (rest c))))

(defn- finds
  "The variables clause `c` can bind."
  [ctx c]
  (let [each (fn [ss] (if (seq ss) (apply set/intersection (map #(set (mapcat (partial finds ctx) %)) ss)) #{}))]
    (case (form c)
      (:pattern :is) (set (filter variable? (terms c)))
      ;; computed from itself, it is only compared
      :value (let [[[_ & args] out] c] (set (remove (set args) (filter variable? (if (vector? out) out [out])))))
      :call (reduce disj (set (filter variable? (rest c))) (asked-of-caller ctx c))
      :or (each (scopes c))
      :or-join (set/intersection (set (second c)) (each (scopes c)))
      #{})))

(defn binds
  "The variables the condition `clauses` binds, calls among them being of `rules`. What it only tests or
   denies is not among them."
  [clauses rules]
  (into #{} (mapcat #(finds {:rules rules} %)) clauses))

(defn binds-alone
  "The variables the condition `clauses` binds with nothing given it, calls among them being of `rules`:
   not one computed from what only its surroundings bind."
  [clauses rules]
  (let [found (fn found [bound c]
                (case (form c)
                  (:pattern :is) (finds {:rules rules} c)
                  :value         (when (every? bound (filter variable? (rest (first c)))) (finds {:rules rules} c))
                  :call          (when (every? bound (filter variable? (asked-of-caller {:rules rules} c))) (finds {:rules rules} c))
                  (:or :or-join) (let [shared (if (= :or-join (form c)) (set (second c)) (constantly true))]
                                   (->> (scopes c)
                                        (map (fn [cs] (reduce (fn [b _] (into b (mapcat #(found b %)) cs)) (set (filter shared bound)) cs)))
                                        (apply set/intersection) (filter shared)))
                  nil))]
    ;; each pass binds what the one before made ready, and there are no more passes to make than clauses
    (reduce (fn [bound _] (into bound (mapcat #(found bound %)) clauses)) #{} clauses)))

(defn- of-anything?
  "Whether the condition `cs`, sharing no variable, is of the whole world: no clause in it is about an
   entity or an argument that is written out, and one is about any."
  [cs]
  (let [about (for [c (every-clause cs) :when (empty? (scopes c))] (if (= :pattern (form c)) (take 1 c) (terms c)))]
    (boolean (and (some seq about) (every? #(every? symbol? %) about)))))

(defn- denied-as-is?
  "Whether a `not` stands before clause `c`, which shares the variables `shared` with what is around it:
   finding a value takes a scope of its own, and so does what is asked of nothing outside."
  [c shared]
  (case (form c)
    :value           false
    (:call :or-join) (boolean (seq shared))
    true))

(declare arrange)

(defn- inside
  "The condition `cs` inside a clause, arranged where `shared` are the variables it has in common with
   its surroundings and `given` those of them it may take as bound."
  [ctx cs shared given at]
  (arrange ctx cs (set shared) (set given) at))

(defn- read-clause
  "Clause `c` read among surroundings that use the variables `around`: its normal form, the variables
   it needs bound first, those it binds, and what is wrong inside it."
  [ctx c around at]
  (if-let [ps (seq (shape-problems ctx c at))]
    {:clause c :needs #{} :binds #{} :problems ps}
    (let [keep-meta #(with-meta % (assoc (meta c) ::written (written c)))
          negated (fn [shared build]
                    (let [{:keys [clauses problems needs]} (inside ctx (first (scopes c)) shared shared at)]
                      {:clause (keep-meta (build clauses)) :needs (set shared) :binds #{}
                       :problems (into (vec problems) (for [v needs :when (not (some #{v} shared))]
                                                        (problem :unbound c at (str "nothing in it binds " v))))}))
          either (fn [shared]
                   (let [olds (if (= :or (form c)) (rest c) (drop 2 c))
                         rs (map-indexed (fn [i cs] (inside ctx cs shared #{} (conj at i))) (scopes c))
                         lacks (fn [r] (into (:needs r) (remove (:binds r)) shared))]
                     {:clause (keep-meta (apply list 'or-join (vec shared) (map #(as-branch %1 (:clauses %2)) olds rs)))
                      :needs (into #{} (comp (mapcat lacks) (filter (set shared))) rs)
                      :binds (into #{} (remove (into #{} (mapcat lacks) rs)) shared)
                      :problems (into (vec (mapcat :problems rs))
                                      (for [r rs, v (:needs r) :when (not (some #{v} shared))]
                                        (problem :unbound c at (str "nothing in its branch binds " v))))}))]
      (case (form c)
        (:pattern :is) {:clause c :needs #{} :binds (finds ctx c)}
        :missing (let [[_ e a] (first c)]
                   {:clause (keep-meta (list 'not [e a '_])) :needs (set (filter variable? [e])) :binds #{}})
        :test    {:clause (with-meta [(apply list (call-parts c))] (meta c))
                  :needs (set (filter variable? (terms c))) :binds #{}}
        :value   {:clause (with-meta [(apply list (call-parts c)) (second c)] (meta c))
                  :needs (set (filter variable? (rest (first c)))) :binds (finds ctx c)}
        :call    (let [asked (asked-of-caller ctx c)]
                   {:clause c :needs (set (filter variable? asked)) :binds (finds ctx c)
                    :problems (when (some blank? asked)
                                [(problem :unbound c at (str (first c) " must be given a value where _ stands"))])})
        :not     (let [cs (first (scopes c)), shared (filterv around (variables cs))]
                   (negated shared #(if (and (= 1 (count %)) (denied-as-is? (first %) shared) (or (seq shared) (not (of-anything? cs))))
                                      (list 'not (first %))
                                      (apply list 'not-join shared %))))
        :not-join (negated (second c) #(apply list 'not-join (second c) %))
        :or      (let [every (finds ctx c)]
                   (either (filterv #(or (every %) (around %)) (distinct (mapcat variables (scopes c))))))
        :or-join (either (second c))))))

(defn- arrange
  "`clauses` in normal form, each after what binds the variables it needs and otherwise as written.
   `shared` are the variables with a meaning outside, `given` those already bound. Answers
   `{:clauses :binds :needs :problems}`, `:needs` the variables nothing here binds and `given` lacks."
  [ctx clauses shared given at]
  (let [bs (mapv #(if (form %) (finds ctx %) #{}) clauses)
        read (vec (map-indexed (fn [i c]
                                 (let [around (into (into shared given) (mapcat bs) (remove #{i} (range (count bs))))]
                                   (assoc (read-clause ctx c around (conj at i)) :i i :written c)))
                               clauses))]
    (loop [pending read, bound given, out [], needs #{}]
      (if (empty? pending)
        {:clauses (mapv :clause out) :binds (into #{} (mapcat :binds) out) :needs needs
         :problems (vec (mapcat :problems (sort-by :i read)))
         :needed-by (into {} (for [r (reverse read), v (:needs r)] [v (:written r)]))}
        (let [ready (first (filter #(every? bound (:needs %)) pending))]
          (if ready
            (recur (filterv #(not= (:i ready) (:i %)) pending) (into bound (:binds ready)) (conj out ready) needs)
            ;; stuck: what the rest needs and no other of the rest binds must come from outside
            (let [lacking (fn [r] (remove bound (:needs r)))
                  outer (for [r pending, v (lacking r)
                              :when (not-any? #(and (not= (:i r) (:i %)) (contains? (:binds %) v)) pending)]
                          v)
                  more (or (seq outer) (lacking (first pending)))]
              (recur pending (into bound more) out (into needs more)))))))))

;; ── what a condition asks of an engine ──────────────────────────────────────

(defn asks
  "What the condition `clauses` (in normal form) asks of an engine beyond patterns, negation,
   alternatives and calls, as `[[feature clause] ..]`. A feature is `[:function f]`, or one of
   `:sort` (`is`), `:each` and `:parts` (a computed value's `[?x ...]` and `[?a ?b]`),
   `:entity-by-id` (an id where a pattern's entity stands), `:set-in-a-variable` (`contains?` of a set
   the condition does not write out), `:none-at-all` (a negation that shares no variable), and, where
   `rules` are given, `:recursion` (a rule that calls itself, or the closure of one)."
  [clauses rules]
  (vec (for [c (every-clause clauses)
             feature (case (form c)
                       :is      [:sort]
                       :call    (when (closure-of rules (first c)) [:recursion])
                       :not-join (when (and (empty? (second c)) (of-anything? (first (scopes c)))) [:none-at-all])
                       :pattern (when-not (symbol? (first c)) [:entity-by-id])
                       (:test :value) (let [[f a] (call-parts c), out (second c)]
                                        (cond-> [[:function f]]
                                          (and (= 'contains? f) (not (set? a))) (conj :set-in-a-variable)
                                          (vector? out) (conj (if (= '... (peek out)) :each :parts))))
                       nil)]
         [feature c])))

(defn- unsupported
  "The problems of what `clauses` ask that an engine's `gaps` name."
  [gaps clauses rules]
  (for [[feature c] (when gaps (asks clauses rules)) :let [why (get gaps feature)]
        says [(if (fn? why) (why c) why)] :when says]
    (assoc (problem :unsupported c [] says) :feature feature)))

;; ── reading a condition, and rules ──────────────────────────────────────────

(defn- context [{:keys [rules functions]}]
  {:rules rules :functions (merge lexicon.condition/functions functions)})

;; a clause that cannot be read binds nothing, so what it leaves unbound is not told as well
(defn- told [problems unbound]
  (if (seq problems) (vec problems) (vec unbound)))

(defn- unbound-problems [{:keys [needs needed-by]} allowed at]
  (for [v (sort-by str needs) :when (not (contains? allowed v))]
    (problem :unbound (get needed-by v) at (str "nothing binds " v))))

(defn check
  "Condition `clauses` read: `{:clauses normal-form :problems [..]}`. The normal form is a condition
   that says the same in fewer forms: `:pattern`, `:is`, `:test`, `:value`, a `:not` of one clause,
   no `:value`, about something its surroundings or itself name, `:not-join`, `:or-join` and `:call`, each clause
   after those that bind what it needs.

   Options: `:given`, the variables bound before it is read; `:find`, those it must bind; `:rules`, as
   `check-rules` answers them (without them a call's name is not looked up); `:functions`, tests an
   engine or a vocabulary has beside `functions`, spelled as there; `:gaps`, what the engine asking does
   not evaluate, `{feature why}` (`asks`, and of a rule `:count`, a head that counts, and
   `:recursion-given`, one that calls itself and must be given a parameter bound), `why` a text or a
   function of the clause that answers one or nil. A problem is `{:refused reason :clause c :at path :says text}`,
   `:at` the clause's place by index, and has the `:feature` it lacks where it is a gap."
  ([clauses] (check clauses {}))
  ([clauses {:keys [given find rules gaps] :as opts}]
   (if-not (sequential? clauses)
     {:clauses [] :problems [(problem :malformed clauses [] "a condition is a vector of clauses")]}
     (let [given (set given)
           r (arrange (context opts) clauses (into given find) given [])
           unfound (remove (into (into given (:binds r)) (:needs r)) find)]
       {:clauses (:clauses r)
        :problems (told (:problems r)
                        (concat (unbound-problems r #{} [])
                                (for [v unfound] (problem :unbound clauses [] (str "nothing binds " v)))
                                (unsupported gaps (:clauses r) rules)))}))))

(defn- head-problems [[nm & params :as head] at]
  (when-not (and (seq? head) (symbol? nm)
                 (every? #(or (variable? %) (and (seq? %) (= 'count (first %)) (= 2 (count %)) (variable? (second %)))) params))
    [(problem :malformed head at "a rule's head is (name ?a ..), a parameter a variable or (count ?v)")]))

(defn- calls-of
  "What each of `rules` calls: `{name #{name ..}}`, a closure calling the rule it is of. `denied?`, only
   what it calls inside a negation, or in a definition whose head counts or whose body computes a value."
  [rules denied?]
  (let [inside-not (fn inside-not [cs]
                     (mapcat (fn [c] (if (#{:not :not-join} (form c)) (every-clause (first (scopes c))) (mapcat inside-not (scopes c)))) cs))
        called (fn [{:keys [params body]}]
                 (let [whole? (or (some seq? params) (some #(= :value (form %)) (every-clause body)))]
                   (:calls (words (if (and denied? (not whole?)) (inside-not body) body)))))]
    (into {} (for [[nm {:keys [definitions]}] rules]
               [nm (into #{} (comp (mapcat called) (mapcat (fn [x] (if-let [b (closure-of rules x)] [x b] [x])))) definitions)]))))

(defn- reached [calls nm]
  (loop [seen #{} todo (vec (calls nm))]
    (if-let [x (peek todo)]
      (if (seen x) (recur seen (pop todo)) (recur (conj seen x) (into (pop todo) (calls x))))
      seen)))

(defn recursive
  "The rules among `rules` (`check-rules`'s) that reach themselves, and the closures any of them calls."
  [rules]
  (let [calls (calls-of rules false)]
    (into (set (filter #(contains? (reached calls %) %) (keys rules)))
          (comp (mapcat val) (filter #(closure-of rules %))) calls)))

(defn closures
  "The definitions of the closures `clauses` call among `rules`, for an engine that evaluates one as the
   rule it is: `[[(calls+ ?a ?b) (calls ?a ?b)] [(calls+ ?a ?b) (calls ?a ?m) (calls+ ?m ?b)]]`."
  [rules clauses]
  (vec (mapcat (fn [nm] (when-let [step (closure-of rules nm)]
                          [[(list nm '?a '?b) (list step '?a '?b)]
                           [(list nm '?a '?b) (list step '?a '?m) (list nm '?m '?b)]]))
               (sort-by str (:calls (words clauses))))))

(defn- circular-problems [rules]
  (let [calls (calls-of rules false)]
    (for [[nm denied] (sort-by (comp str key) (calls-of rules true))
          d (sort-by str denied) :when (or (= d nm) (contains? (reached calls d) nm))]
      (assoc (problem :circular (first (keep (fn [{:keys [params]}] (apply list nm params)) (:definitions (get rules nm)))) []
                      (str nm " denies, counts or computes from " (if (= d nm) "its own rows" (str d ", which rests on it"))))
             :rule nm))))

(defn- rule-gaps
  "What the definitions `ds` ask that `gaps` name."
  [gaps rules ds]
  (when gaps
    (let [again (when (some gaps [:recursion :recursion-given]) (recursive rules))]
      (for [{:keys [name params body needs]} ds
            p (concat (unsupported gaps body rules)
                      (for [[feature asked?] [[:recursion (contains? again name)] [:count (some seq? params)]
                                                  [:recursion-given (and (contains? again name) (seq needs))]]
                            :when (and asked? (contains? gaps feature))]
                        (assoc (problem :unsupported (apply list name params) [] (get gaps feature)) :feature feature)))]
        (assoc p :rule name)))))

(defn check-rules
  "Rule definitions `[[(name ?a ..) clause ..] ..]` read: `{:rules {name {:arity :needs :definitions}}
   :problems [..]}`. `:needs` are the indexes of the parameters a call must give bound, and each of
   `:definitions` is `{:params [..] :body normal-form}`. A problem names its `:rule`. Options as
   `check`'s, `:rules` those already read, which the definitions may call and add to."
  ([defs] (check-rules defs {}))
  ([defs opts]
   (let [bad (vec (mapcat (fn [i [head]] (map #(assoc % :rule (when (seq? head) (first head))) (head-problems head [i]))) (range) defs))
         defs (vec (remove (fn [[head]] (seq (head-problems head []))) defs))
         ctx (context opts)
         base (reduce (fn [m [[nm & ps]]] (update m nm #(or % {:arity (count ps) :needs #{}}))) (or (:rules opts) {}) defs)
         read (fn [rules]
                (mapv (fn [i [[nm & params] & body]]
                        (let [inner (into #{} (map #(if (seq? %) (second %) %)) params)
                              r (arrange (assoc ctx :rules rules) body inner #{} [i])
                              lacks (into (:needs r) (remove (:binds r)) inner)]
                          {:name nm :params (vec params) :body (:clauses r)
                           ;; what a definition that cannot be read leaves unbound says nothing of its callers
                           :needs (if (seq (:problems r)) #{} (into #{} (keep-indexed (fn [k p] (when (contains? lacks p) k))) params))
                           :problems (into (told (:problems r)
                                                 (concat (unbound-problems r inner [i])
                                                         (for [p params :when (and (seq? p) (contains? lacks (second p)))]
                                                           (problem :unbound (cons nm params) [i] (str "nothing binds " (second p))))))
                                           (when (not= (count params) (:arity (get rules nm)))
                                             [(problem :arity (cons nm params) [i] (str nm " is defined with different numbers of parameters"))]))}))
                      (range) defs))
         settle (loop [rules base]
                  (let [ds (read rules)
                        more (reduce (fn [m {:keys [name needs]}] (update-in m [name :needs] into needs)) rules ds)]
                    (if (= more rules) {:rules rules :ds ds} (recur more))))
         rules (reduce (fn [m {:keys [name] :as d}] (update-in m [name :definitions] (fnil conj []) (select-keys d [:params :body])))
                       (:rules settle) (:ds settle))]
     {:rules rules
      :problems (-> bad
                    (into (mapcat (fn [{:keys [name problems]}] (map #(assoc % :rule name) problems))) (:ds settle))
                    (into (circular-problems rules))
                    (into (rule-gaps (:gaps opts) rules (:ds settle))))})))

(defn refuse!
  "Throw the first of `problems`, in words; answer nil when there is none."
  [problems]
  (when-let [{:keys [refused clause says]} (first problems)]
    (throw (ex-info (str "refused (" (name refused) "): " says ", in " (pr-str clause))
                    (assoc (first problems) :problems (vec problems) :refused refused)))))
