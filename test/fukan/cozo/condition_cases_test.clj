(ns fukan.cozo.condition-cases-test
  "The store held to what the condition language means. Every shared case (`lexicon.condition-cases`)
   answers the rows it says, is refused for the reason it says, or asks for one of the store's `gaps`
   and is refused for that; `differs` are the cases it answers otherwise. And conditions drawn at random
   over small worlds answer the same here as in verdict, the language's other engine."
  (:require [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check :as tc]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [clojure.walk :as walk]
            [fukan.canvas.core.structure :refer [defstructure]]
            [fukan.cozo.mirror :as mirror]
            [fukan.cozo.query :as cq]
            [lexicon.condition :as condition]
            [lexicon.condition-cases :as cases]
            [verdict.query :as verdict]))

(defstructure CcItem "A kind of the cases' world." {})
(defstructure CcBox "Another." {})
(defstructure CcGift "One that is a kind of the first." {} (sub CcItem))

(def ^:private tags {:item ::CcItem :box ::CcBox :gift ::CcGift})

;; ── the two engines ─────────────────────────────────────────────────────────

(defn- in-store
  "A value as the store holds it: a keyword as its text."
  [x]
  (walk/postwalk #(if (keyword? %) (subs (str %) 1) %) x))

(defn- answered
  "The rows `f` answers, or the reason it is refused: a gap as `[:gap feature]`, and what the store
   itself did not run, which no condition that was read should be, as `(:engine code)`."
  [f]
  (try (set (f))
       (catch clojure.lang.ExceptionInfo e
         (let [{:keys [refused feature code]} (ex-data e)]
           (cond feature [:gap feature] refused refused code (list :engine code) :else (throw e))))))

(defn- store
  "`world` in the store: a function from a case to what it answers there, an entity as `[kind id]`."
  [world]
  (let [entities (for [[k es] world, id (sort (keys es))] [k id])
        eids     (zipmap entities (rest (range)))
        entity   (set/map-invert eids)
        db       (mirror/load-datoms
                  (for [[[k :as e] eid] eids
                        [a v] (assoc (get-in world e) :structure/of (tags k))
                        x (if (coll? v) v [v])]
                    [eid a (if-let [to (cases/refs a)] (eids [to x]) x)]))
        sorted   #(condition/rewrite (fn [c] (if (= :is (condition/form c)) (list 'is (second c) (tags (nth c 2))) c)) %)]
    (fn [{:keys [find where rules entities given]}]
      (answered (fn [] (for [row (apply cq/q (vec (concat [:find] find [:in '$ '%] (keys given) [:where] (sorted where)))
                                  db (mapv (fn [[head & body]] (into [head] (sorted body))) rules) (vals given))]
                   (mapv (fn [v x] (if (get entities v) (entity x) x)) find row)))))))

(defn- in-memory
  "`world` in verdict, as `store`."
  [world]
  (fn [{:keys [find where rules entities given]}]
    (answered #(for [row (verdict/query (verdict/context world (or rules []) {:refs cases/refs}) {:find find :where where} (or given {}))]
                 (mapv (fn [v x] (if-let [k (get entities v)] [k x] x)) find row)))))

(defn- asked-in-vain
  "Which of `gaps` the case asks for."
  [gaps {:keys [where rules find given]}]
  (let [read (condition/check-rules (or rules []) {:gaps gaps})]
    (into #{} (keep :feature)
          (concat (:problems read)
                  (:problems (condition/check where {:rules (:rules read) :given (keys given) :find find :gaps gaps}))))))

;; ── the shared cases ────────────────────────────────────────────────────────

(def ^:private differs
  "What the store answers otherwise, `{case [rows why]}`."
  {:keyword-is-no-text [#{[[:item "i1"]] [[:item "i3"]]} "the store keeps no keyword: one is its text"]})

(deftest every-case
  (let [answer (store cases/world)]
    (doseq [{:keys [says rows refused] :as c} cases/cases
            :let [answered (answer c)
                  vain     (asked-in-vain cq/gaps c)]]
      (testing (str (:case c) ": " says)
        (cond
          (differs (:case c)) (is (= (first (differs (:case c))) answered))
          (seq vain)          (is (contains? (into (if refused #{refused} #{}) (map #(vector :gap %)) vain) answered))
          :else               (is (= (or refused (into #{} (map (partial mapv #(if (vector? %) % (in-store %)))) rows)) answered)))
        (is (= answered (answer (update c :where (comp vec reverse)))) "whatever order its clauses are in")))))

(deftest every-gap-is-shown
  (is (= (set (keys cq/gaps)) (into #{} (mapcat #(asked-in-vain cq/gaps %)) cases/cases))
      "each thing the store does not answer has a case that asks for it"))

;; ── conditions drawn at random ──────────────────────────────────────────────

(def ^:private a-name (gen/elements ["a" "ab" "B" "b"]))
(def ^:private a-rank (gen/elements [0 1 2]))
(def ^:private a-state (gen/elements [:open :done]))

(defn- entities-of
  "Up to three entities of a kind, each with some of the attributes `attrs` (`{attribute generator}`)."
  [ids id-attr attrs]
  (gen/fmap #(into {} (remove nil?) %)
            (apply gen/tuple
                   (for [id ids]
                     (gen/let [there? (gen/frequency [[4 (gen/return true)] [1 (gen/return false)]])
                               vs (apply gen/tuple (for [[a g] attrs] (gen/frequency [[1 (gen/return nil)] [3 (gen/fmap #(vector a %) g)]])))]
                       (when there? [id (into {id-attr id} vs)]))))))

(def ^:private a-world
  (gen/let [items (entities-of ["i1" "i2" "i3"] :item/id
                               {:item/name a-name :item/rank a-rank :item/state a-state
                                :item/tags (gen/set (gen/elements [:red :big]) {:max-elements 2})})
            boxes (entities-of ["i1" "b2"] :box/id {:box/label a-name :box/size a-rank})
            links (gen/vector (gen/tuple (gen/elements [:item :box]) gen/nat gen/nat) 1 6)]
    ;; a reference names an entity there is
    (let [ids (vec (sort (keys items)))]
      (reduce (fn [w [k from to]]
                (let [froms (vec (sort (keys (w k))))]
                  (if (or (empty? ids) (empty? froms))
                    w
                    (assoc-in w [k (froms (mod from (count froms))) (if (= :item k) :item/next :box/holds)] (ids (mod to (count ids)))))))
              {:item items :box boxes} links))))

(def ^:private terms
  "What may stand for a value of each domain: a few variables of its own, and values written out."
  {:item  (gen/elements '[?x ?y ?z])
   :box   (gen/elements '[?b ?c])
   :name  (gen/frequency [[4 (gen/elements '[?n ?m])] [1 a-name]])
   :rank  (gen/frequency [[4 (gen/elements '[?r ?s])] [1 a-rank]])
   :state (gen/frequency [[3 (gen/return '?t)] [2 a-state]])
   :tag   (gen/elements [:red :big '_])})

(def ^:private a-pattern
  (gen/one-of (for [[e a v] [[:item :item/name :name] [:item :item/rank :rank] [:item :item/state :state]
                             [:item :item/tags :tag] [:item :item/next :item]
                             [:box :box/label :name] [:box :box/size :rank] [:box :box/holds :item]]]
                (gen/let [x (terms e), y (gen/frequency [[5 (terms v)] [1 (gen/return '_)]])] [x a y]))))

(def ^:private a-test
  (gen/one-of
   [(gen/let [d (gen/elements [:name :rank]), op (gen/elements '[= not= < > <= >=]), a (terms d), b (terms d)] [(list op a b)])
    (gen/let [d (gen/elements [:item :box :state]), op (gen/elements '[= not=]), a (terms d), b (terms d)] [(list op a b)])
    (gen/let [x (terms :item), b (terms :box)] [(list 'not= x b)])
    (gen/let [ns (gen/set a-name {:max-elements 3}), v (gen/elements '[?n ?m])] [(list 'contains? ns v)])
    (gen/let [v (gen/elements '[?n ?m]), p (gen/elements ["" "a" "B"])] [(list 'starts-with? v p)])
    (gen/let [x (terms :item), a (gen/elements [:item/name :item/rank :item/next :item/tags])] [(list 'missing? x a)])]))

(def ^:private a-value
  "A computed value, one or each of several."
  (gen/let [n (gen/elements '[?n ?m]), m (gen/elements '[?n ?m]), r (gen/elements '[?r ?s])
            s (gen/elements ["a" "b"])]
    (gen/elements [[(list 'count n) r] [(list 'str n s) m] [(list 'str s n) m]
                   [(list 'prefixes n s) [m '...]] [(list 're-seq "a|b" n) [m '...]]])))

(defn- a-call [rules]
  (gen/let [nm (gen/elements rules), x (terms :item), y (terms :item)] (list nm x y)))

(defn- some-of [g lo hi] (gen/vector g lo hi))

(def ^:private binders
  "A pattern that binds each variable."
  '{?x [?x :item/id _], ?y [?y :item/id _], ?z [?z :item/id _], ?b [?b :box/id _], ?c [?c :box/id _],
    ?n [_ :item/name ?n], ?m [_ :box/label ?m], ?r [_ :item/rank ?r], ?s [_ :box/size ?s], ?t [_ :item/state ?t]})

(defn- completed
  "The clauses `binding` and `more`, mostly with what binds every variable of `more`."
  [binding more]
  (gen/fmap #(into binding (concat more %))
            (gen/frequency [[9 (gen/return (keep binders (remove (set (condition/variables binding)) (condition/variables more))))]
                            [1 (gen/return [])]])))

(defn- a-clause
  "A clause of any form that may call `rules`. A `-join` shares variables its conditions name, once in
   a while one they do not."
  [rules]
  (gen/recursive-gen
   (fn [inner]
     (let [several (gen/bind (some-of inner 1 2) #(completed [] %))
           ;; branches that mostly bind the same, as one the store derives on its own has to
           several-ways (gen/let [css (some-of several 1 3), alike? (gen/frequency [[5 (gen/return true)] [1 (gen/return false)]])]
                          (let [vs (distinct (mapcat condition/variables css))]
                            (if alike? (mapv #(into % (keep binders) (remove (set (condition/variables %)) vs)) css) css)))
           branch  #(if (= 1 (count %)) (first %) (list* 'and %))
           sharing (fn [conditions]
                     (let [in-all (apply set/intersection (map (comp set condition/variables) conditions))]
                       (gen/fmap (comp vec distinct)
                                 (some-of (gen/elements (or (seq (sort in-all)) '[?x])) 1 2))))]
       (gen/one-of [(gen/fmap #(list* 'not %) several)
                    (gen/let [cs several, vs (sharing [cs])] (list* 'not-join vs cs))
                    (gen/fmap #(list* 'or (map branch %)) several-ways)
                    (gen/let [css several-ways, vs (sharing css)] (list* 'or-join vs (map branch css)))])))
   (gen/frequency [[10 a-pattern] [4 a-test] [1 a-value] [4 (a-call rules)]])))

(def ^:private a-case
  "Patterns that bind, clauses of any form, mostly with what binds their variables, in any order; two
   of its rules drawn too."
  (gen/let [binding (some-of a-pattern 1 2)
            more    (some-of (a-clause '[after beside either]) 0 3)
            drawn   (gen/vector (gen/let [lead (gen/elements '[[?x :item/next ?y] [?y :item/next ?x] (after ?x ?y)])
                                          body (some-of (a-clause '[after beside]) 0 2)]
                                  (completed [lead] body))
                                2)
            where   (gen/bind (completed binding more) gen/shuffle)]
    (let [found (vec (condition/variables binding))]
      {:find     (if (seq found) found '[?x])
       :entities '{?x :item ?y :item ?z :item ?b :box ?c :box}
       :where    where
       :rules    (into '[[(after ?p ?q) [?p :item/next ?q]]
                         [(beside ?p ?q) (or (after ?p ?q) (after ?q ?p))]]
                       (for [body drawn] (into '[(either ?x ?y)] body)))})))

(def ^:private drawn (atom {}))

(defn- a-gap? [a b] (boolean (some vector? [a b])))

(defn- agree?
  "Whether the store's answer `a` and verdict's `b` are one: the same rows, or both a refusal (which of
   two things wrong is told first is no matter). One that names a gap leaves nothing to compare."
  [a b]
  (or (a-gap? a b)
      (and (keyword? a) (keyword? b))
      (and (set? a) (set? b) (= a (into #{} (map (partial mapv #(if (vector? %) % (in-store %)))) b)))))

(def ^:private engines-agree
  (prop/for-all [world a-world, cs (gen/vector a-case 8)]
    (let [here (store world), there (in-memory world)]
      (every? (fn [c]
                (let [a (here c), b (there c)]
                  (swap! drawn update (cond (a-gap? a b) :gap (keyword? b) b (seq b) :rows :else :none) (fnil inc 0))
                  (agree? a b)))
              cs))))

(deftest drawn-conditions-answer-the-same-in-both-engines
  ;; one seed, so a red run is red again; another is a matter of changing it
  (let [{:keys [pass? shrunk]} (tc/quick-check 150 engines-agree :seed 20261228 :max-size 30)]
    (is pass? (when-not pass?
                (let [[world cs] (:smallest shrunk)]
                  (pr-str world (for [c cs :let [a ((store world) c) b ((in-memory world) c)] :when (not (agree? a b))]
                                  [(dissoc c :entities) :store a :verdict b])))))
    (is (< 200 (:rows @drawn 0)) (str "enough of them have an answer: " @drawn))))
