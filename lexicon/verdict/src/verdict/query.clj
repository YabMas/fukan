(ns verdict.query
  "Lexicon's condition language (`lexicon.condition`) evaluated over a WORLD held in memory,
   `{kind {id {attribute value}}}`, read as [entity attribute value] facts: the attribute's namespace
   is the kind of entity it lives on, nil is no fact, a collection is one fact per element, and a map
   is an embedded value, taken apart with `get`.

   What a condition may say, and what it means, is the language's. A condition is read once into its
   normal form, each clause after what binds it, and only that is evaluated here. `gaps` is what this
   engine does not evaluate; a condition that asks for one is refused, naming it."
  (:require [clojure.string :as str]
            [clojure.walk :as walk]
            [lexicon.condition :as condition]))

(def gaps
  "What of the language is not evaluated here, `{feature why}` (`condition/asks`)."
  {:sort             "verdict's worlds hold no sorts: ask for a fact of the kind, [?e :kind/id _]"
   :recursion        "verdict follows no rule into itself, nor a closure"
   :count            "verdict counts no rows in a rule's head: collect them and count"})

(defn lvar? [x] (condition/variable? x))
(defn blank? [x] (condition/blank? x))

(defn kind-of
  "The entity kind an attribute belongs to: its namespace."
  [a]
  (keyword (namespace a)))

(defn values-of
  "The facts' values an attribute's stored value stands for: none for nil, each element of a
   (non-map) collection, else the value itself."
  [x]
  (cond (nil? x) []
        (map? x) [x]
        (coll? x) (remove nil? x)
        :else [x]))

;; ── bindings ────────────────────────────────────────────────────────────────
;; A binding is `{?variable value}`. An entity is bound to its id, and its kind, where a clause said
;; it, is kept beside the binding: two entities are the same when both are.

(defn- resolve-term
  "[bound? value] of term `t` under binding `b`."
  [b t]
  (cond (lvar? t) (if (contains? b t) [true (get b t)] [false nil])
        (blank? t) [false nil]
        :else [true t]))

(defn- kind-in [b t] (get (::kinds (meta b)) t))
(defn- with-kind [b t k] (if (and k (lvar? t) (not (kind-in b t))) (vary-meta b assoc-in [::kinds t] k) b))
(defn- other-kind? [k k2] (and k k2 (not= k k2)))

(defn- bind-term
  "`b` with term `out` bound to `v`, of kind `k` where that is known, or nil when they disagree."
  ([b out v] (bind-term b out v nil))
  ([b out v k]
   (let [[bound? x] (resolve-term b out)]
     (cond (blank? out) b
           bound? (when (and (= x v) (not (other-kind? k (kind-in b out)))) (with-kind b out k))
           :else (with-kind (assoc b out v) out k)))))

;; ── functions ───────────────────────────────────────────────────────────────

(defn- unlike! [call why]
  (condition/refuse! [{:refused :unlike :clause call :at [] :says why}]))

(defn- order
  "Negative, zero or positive as `a` comes before, is or comes after `b`."
  [call a b]
  (cond (or (and (number? a) (number? b)) (and (string? a) (string? b))) (compare a b)
        (and (keyword? a) (keyword? b)) (compare (str a) (str b))
        :else (unlike! call (str (pr-str a) " and " (pr-str b) " have no order between them"))))

(defn- cyclic? [pairs]
  (let [ps (filter #(and (sequential? %) (= 2 (count %))) (values-of pairs))
        succ (reduce (fn [m [a b]] (update m a (fnil conj #{}) b)) {} ps)
        reach (fn reach [from seen]
                (reduce (fn [seen n] (if (seen n) seen (reach n (conj seen n)))) seen (succ from)))]
    (boolean (some (fn [[a _]] (contains? (reach a #{}) a)) ps))))

(defn- prefixes [s separator]
  (for [n (range (inc (count s))) :let [p (subs s 0 n)] :when (or (= p s) (str/starts-with? s (str p separator)))] p))

(def ^:private evaluated
  "The language's functions, as this engine computes them; the ordering ones are `order`'s."
  {'= =, 'not= not=, 'contains? contains?, 'nil? nil?, 'some? some?, 'true? true?, 'false? false?, 'string? string?
   'blank? str/blank?, 'starts-with? str/starts-with?, 'ends-with? str/ends-with?, 'includes? str/includes?
   'empty? empty?, 'cyclic? cyclic?, 'count count, 'get get, 'identity identity, 'str str, '+ +, '- -, 'inc inc
   'prefixes prefixes, 're-seq (fn [pattern s] (map #(if (vector? %) (first %) %) (re-seq (re-pattern pattern) s)))})

(def ^:private by-order {'< neg?, '<= (complement pos?), '> pos?, '>= (complement neg?), 'compare identity})

(defn- takes? [domain x]
  (case domain
    :number (number? x)
    :text (string? x)
    :collection (or (coll? x) (string? x))
    true))

(defn- answer
  "The function `f` of `args`; nil when it has no answer (`condition/functions`)."
  [call f args]
  (let [{:keys [answers takes] on-nil :nil} (get condition/functions f)
        domains (if (vector? (first takes)) (repeat (ffirst takes)) takes)]
    (if (and (not on-nil) (some nil? args))
      (when (= :test answers) false)
      (do (doseq [[d x] (map vector domains args) :when (and (some? x) (not (takes? d x)))]
            (unlike! call (str f " does not take " (pr-str x))))
          (if-let [g (by-order f)]
            (g (order call (first args) (second args)))
            (apply (evaluated f) args))))))

;; ── clauses, in normal form ─────────────────────────────────────────────────
;; Each is read once into a step, `(step ctx binding)`: the bindings that extend it and satisfy the
;; clause. A condition is asked once per binding of what surrounds it, so nothing of how it is
;; written is looked at again.

(defn- calling
  "`[f & args]` as a function of a binding."
  [[f & args :as call]]
  (let [same? (#{'= 'not=} f)]
    (fn [b]
      (if (and same? (other-kind? (kind-in b (first args)) (kind-in b (second args))))
        (= 'not= f)
        (answer call f (mapv #(second (resolve-term b %)) args))))))

(defn- value-step
  "A computed value bound to its output: a term, each element of a collection, or a tuple's parts."
  [[call out]]
  (let [f (calling call)
        kind-of-arg (if (= 'identity (first call)) #(kind-in % (second call)) (constantly nil))]
    (fn [_ b]
      (let [r (f b)]
        (cond
          (nil? r) nil
          (and (vector? out) (= '... (peek out))) (keep #(bind-term b (first out) %) (values-of (if (map? r) [r] r)))
          (vector? out) (when (and (sequential? r) (= (count r) (count out)))
                          (when-let [b' (reduce (fn [b [t v]] (or (bind-term b t v) (reduced nil))) b (map vector out r))] [b']))
          :else (when-let [b' (bind-term b out r (kind-of-arg b))] [b']))))))

(defn- pattern-step [[e a v]]
  (let [k (kind-of a)]
    (fn [{:keys [world refs]} b]
      (let [[e? ev] (resolve-term b e)
            [v? vv] (resolve-term b v)
            to (get refs a)
            cands (cond (not e?) (get world k)
                        (other-kind? k (kind-in b e)) nil
                        :else (when-let [m (get-in world [k ev])] [[ev m]]))]
        (for [[id m] cands
              x (values-of (get m a))
              :when (or (not v?) (= x vv))
              :let [b' (some-> (bind-term b e id k) (bind-term v x to))]
              :when b']
          b')))))

(defn- run
  "Every extension of the bindings `bs` that satisfies each of `steps`."
  [ctx bs steps]
  (reduce (fn [bs step] (mapcat #(step ctx %) bs)) bs steps))

(defn- call-step [[nm & args]]
  (fn [{:keys [rules] :as ctx} b]
    (distinct
     (for [{:keys [params steps]} (get-in rules [nm :definitions])
           :let [rb (reduce (fn [rb [p x]]
                              (let [[bound? v] (resolve-term b x)]
                                (if bound? (or (bind-term rb p v (kind-in b x)) (reduced nil)) rb)))
                            {} (map vector params args))]
           :when rb
           r (run ctx [rb] steps)
           :let [b' (reduce (fn [b' [p x]] (or (bind-term b' x (get r p) (kind-in r p)) (reduced nil))) b (map vector params args))]
           :when b']
       b'))))

(defn- steps-of [clauses]
  (mapv (fn [c]
          (let [shared (second c)
                inside (mapv steps-of (condition/scopes c))]
            (case (condition/form c)
              :pattern  (pattern-step c)
              :test     (let [f (calling (first c))] (fn [_ b] (when (f b) [b])))
              :value    (value-step c)
              :not      (fn [ctx b] (when (empty? (run ctx [b] (first inside))) [b]))
              :not-join (fn [ctx b] (when (empty? (run ctx [(select-keys b shared)] (first inside))) [b]))
              :or-join  (fn [ctx b]
                          (distinct (for [steps inside, r (run ctx [(select-keys b shared)] steps)]
                                      (reduce (fn [b v] (bind-term b v (get r v) (kind-in r v))) b shared))))
              :call     (call-step c)
              ;; what verdict does not evaluate is refused before it is asked
              (fn [_ _] (condition/refuse! [{:refused :unsupported :clause c :at [] :says "verdict does not evaluate it"}])))))
        clauses))

;; ── asking ──────────────────────────────────────────────────────────────────

(defn compile-rules
  "Rule definitions `[[(name ?a ?b) clause ..] ..]` read: `{:rules :problems}` (`condition/check-rules`)."
  [defs]
  (let [{:keys [rules problems]} (condition/check-rules defs {:gaps gaps})]
    {:rules (into {} (for [[nm rule] rules]
                       [nm (update rule :definitions (partial mapv #(assoc % :steps (steps-of (:body %)))))]))
     :problems problems}))

(defn context
  "What conditions are asked of: `world`, with `rules` (`compile-rules`'s, or the definitions) to call.
   `refs` says which attributes name an entity and of what kind, `{attribute kind}`. A condition read
   once is kept in `plans`, an atom."
  ([world rules] (context world rules {}))
  ([world rules {:keys [refs plans]}]
   (let [read (if (map? rules) rules (compile-rules rules))]
     {:world world :rules (:rules read) :problems (:problems read) :refs refs :plans (or plans (atom {}))})))

(defn- plan
  "The steps of `clauses`, to be run with the variables `given` bound and find `find`; refused when
   they are no condition, or ask what is not evaluated here."
  [{:keys [rules problems plans]} clauses given find]
  (let [k [clauses given find]]
    (or (get @plans k)
        (let [read (condition/check clauses {:rules rules :given given :find find :gaps gaps})]
          (condition/refuse! (:problems read))
          (condition/refuse! problems)
          (get (swap! plans assoc k (steps-of (:clauses read))) k)))))

(defn q
  "Distinct bindings extending `b` (default {}) that satisfy `clauses` in `ctx`."
  ([ctx clauses] (q ctx clauses {}))
  ([ctx clauses b] (distinct (run ctx [b] (plan ctx clauses (set (keys b)) nil)))))

(defn holds? [ctx clauses b] (boolean (seq (q ctx clauses b))))

(defn query
  "{:find [?a ..] :where [..]} as a set of tuples; `b` binds variables beforehand (Datomic's :in)."
  ([ctx qm] (query ctx qm {}))
  ([ctx {:keys [find where]} b]
   (set (for [r (run ctx [b] (plan ctx where (set (keys b)) find))] (mapv #(get r %) find)))))

;; ── reading a query (for static checks and renderings) ─────────────────────

(defn attributes
  "Every attribute `clauses` read, through the rules they call (`compile-rules`'s)."
  ([clauses] (attributes clauses {}))
  ([clauses {:keys [rules]}]
   (loop [todo [clauses] seen #{} out #{}]
     (if-let [cs (first todo)]
       (let [{:keys [attributes calls]} (condition/words cs)
             calls (remove seen calls)]
         (recur (into (vec (rest todo)) (mapcat #(map :body (get-in rules [% :definitions]))) calls)
                (into seen calls) (into out attributes)))
       out))))

(defn subst
  "Term `t` with every bound variable replaced by its value (walks maps and vectors)."
  [b t]
  (cond (lvar? t) (if (contains? b t) (get b t) (throw (ex-info (str "unbound variable " t) {:var t})))
        (map? t) (into {} (map (fn [[k v]] [(subst b k) (subst b v)])) t)
        (vector? t) (mapv #(subst b %) t)
        (set? t) (set (map #(subst b %) t))
        :else t))

(defn rename-self
  "Clauses written over `?self` read about variable `v` instead."
  [clauses v]
  (walk/postwalk #(if (= '?self %) v %) clauses))
