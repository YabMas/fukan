(ns fukan.cozo.query
  "The general datalog → CozoScript query compiler — the kernel query primitive on Cozo.
   What a clause may say and what it means is Lexicon's (`lexicon.condition`): a where and a rule
   are read there first, checked and put in normal form, and this compiles that form, an engine for
   the language beside verdict's. `gaps` lists what of it the store is not asked; a condition that
   asks for one is refused by name. The vocab-rule index and the reachability closure are here too;
   `fukan.cozo.law` builds the law engine on top. `q`/`entity` are the read API the lens engine,
   readers, and print-duals call.

   The store keeps no keyword: one is text in it, in a fact and in a condition alike (`clit`,
   `mirror/classify`), so `:open` and \"open\" are one value here and two in the language.

   `q` compiles a query — relation (`[:find ?a ?b]`) and collection
   (`[:find [?v …]]`) find specs, an `:in` of `$` + optional `%` (rules) + bound scalar
   params, and the full where/rule machinery — and runs it. Every clause compiles to DIRECT
   stored-relation access (never a view — see `compile-datom`, where the reason is measured),
   so EIDS COME BACK NATIVE (an opaque Int handle) and leaf values in their real
   Int/String/Bool type.

   `entity` resolves an eid to its attribute map — the `d/entity` replacement — with values
   in their real types (Int/String/Bool from the typed buckets)."
  (:require [clojure.string :as str]
            [clojure.walk :as walk]
            [fukan.canvas.core.attribute :as attribute]
            [fukan.canvas.core.structure :as structure]
            [fukan.cozo.db :as db]
            [fukan.cozo.mirror :as mirror]
            [lexicon.condition :as condition]))

;; ── term + name helpers ───────────────────────────────────────────────────────
(def ^:private dvar? condition/variable?)
(defn ^{:malli/schema [:=> [:cat :any] :string]} cvar
  "?e → e — a datalog var → a CozoScript variable name, every non-alphanumeric char folded to
   `_` the way `rname` folds a rule name. A datalog var is an ordinary Clojure symbol and
   `?from-band` is the natural way to write one; without the fold it lowers to the invalid
   identifier `from-band`, and the law it appears in fails closed as UNDECIDABLE. Offender var
   names travel to consumers now (`law/check`'s `:vars`), so they are chosen to READ, and a
   compiler that refused the readable spelling would be choosing the wrong master."
  [t]
  (str/replace (subs (name t) 1) #"[^A-Za-z0-9]" "_"))
(defn- clit
  "A datalog literal → its CozoScript form, MATCHING the typed `triple` view: a keyword
   is the colon-stripped quoted string the mirror stores (:calls → 'calls'), a string is
   quoted ('ref'), and a boolean/integer is the NATIVE cozo literal (true, 42) — never
   quoted — so it equals the native leaf the typed view returns. Other compound values
   the mirror pr-str's, so they compare as quoted strings."
  [v]
  (cond
    (keyword? v) (str \' (subs (str v) 1) \')
    (boolean? v) (str v)
    (integer? v) (str v)
    :else        (str \' (str/escape (str v) {\\ "\\\\", \' "\\'"}) \')))
(defn- cterm "a datalog term → its CozoScript form (var → name, literal → quoted)"
  [t] (if (dvar? t) (cvar t) (clit t)))
(defn- attr "​:rel/from → rel/from" [kw] (subs (str kw) 1))
(defn- rname
  "A datalog rule head/call symbol → a CozoScript rule name: `r_`-prefixed over the algebra's
   identifier fold (`structure/rule-name`), which covers the WHOLE symbol — `module-depends` →
   `r_module_depends`, `fukan.common.vocab.code.operation/Operation` →
   `r_fukan_common_vocab_code_operation_Operation`. Cozo accepts a name that long.

   The fold is the algebra's and not this compiler's so that the registry can refuse a sort-name
   collision over the same one; folding only `(name sym)` here is what dropped the namespace and
   made a derived sort's kind rule answer across namespaces."
  [sym]
  (str "r_" (structure/rule-name sym)))


;; ── storage buckets: which typed relation holds an attribute's datoms ─────────
;; Every clause compiles to DIRECT stored-relation access (`*t_str[e, 'attr', v]`), never to a
;; view. This is a PERFORMANCE-CRITICAL invariant, measured, not a preference: a view is a rule,
;; a rule is materialized, and a materialized relation carries NO key — so every join over it
;; degrades to a scan. Against the stored relations Cozo drives from an attribute scan and then
;; uses the `(e, a, v)` PRIMARY KEY for e-bound prefix lookups. On clojure-mcp (72 ns / 659 fns)
;; the same nine-way join measured 80.10s through the old unified `triple` view and 0.59s
;; direct — ~136x. Dropping the view's `to_string` alone recovered only 10x of that; the
;; remaining 12x is the materialization itself, so a "fixed" view is not a fix.
;; EIDS ARE THEREFORE NATIVE Ints (the view used to stringify them, which also made every join
;; key a COMPUTED value — no index could ever apply).

(def ^:dynamic *attr-buckets*
  "attr-string → #{bucket-name} for the db being compiled against, bound by `q`/`check`. Lets a
   var-valued clause pick the ONE bucket its attribute actually occupies. Unbound (nil) is
   correct but slow: the clause falls back to a per-attribute union helper."
  nil)

(defn- bucket-of-literal
  "The typed bucket a LITERAL value lands in — mirroring `fukan.cozo.mirror/classify`, so a clause
   with a literal value needs no index at all: it classifies itself. (A literal whose attribute
   does not occupy that bucket simply matches nothing, which is the right answer.)"
  [v]
  (cond (boolean? v) "t_bool"
        (integer? v) "t_int"
        :else        "t_str"))

(defn- ^{:malli/schema [:=> [:cat :CozoDb] :any]}
  attr-buckets
  "Read `attr → #{bucket}` off `cdb` — which typed relation(s) hold each attribute's datoms.
   Exact and self-maintaining (no static table to rot); in practice one attribute spans buckets
   (the generic scalar leaf, authored at more than one type)."
  [cdb]
  (reduce (fn [m b]
            (reduce (fn [m [a]] (update m a (fnil conj #{}) b)) m
                    (db/q cdb (str "?[a] := *" b "[e, a, v]"))))
          {} ["t_int" "t_str" "t_bool"]))

(def ^:private substrate-buckets
  "The bucket each SUBSTRATE attribute always occupies — fixed by the mirror's own encoding rather
   than by what happens to be stored, so these compile to direct access with no db in hand (and with
   no per-db index lookup). Only `:val/*` leaf scalars vary by authored type."
  {"rel/from"     #{"t_int"}
   "rel/to"       #{"t_int"}
   "rel/order"    #{"t_int"}
   "rel/kind"     #{"t_str"}
   "structure/of" #{"t_str"}
   "entity/name"  #{"t_str"}
   "entity/id"    #{"t_str"}
   "digest/self"  #{"t_str"}
   "digest/with-doc" #{"t_str"}
   "digest/before" #{"t_str"}})

(defn- buckets-for
  "The bucket(s) a `[?e :attr v]` clause must read: a literal value classifies itself; a substrate
   attribute is fixed by the mirror's encoding; otherwise consult `*attr-buckets*`, falling back to
   all three (correct, slower) when unbound."
  [attr-kw v-term]
  (let [a (attr attr-kw)]
    (cond
      (not (dvar? v-term))            #{(bucket-of-literal v-term)}
      (substrate-buckets a)           (substrate-buckets a)
      (get *attr-buckets* a)          (get *attr-buckets* a)
      :else                           #{"t_int" "t_str" "t_bool"})))

(defn- compile-datom
  "A `[?e :attr ?v]` clause → `[fragment extra-rules refs]`. Single bucket (the overwhelming
   majority) → direct stored-relation access, which is the whole point. Several → a per-attribute
   union helper, named by attribute so it dedupes across clauses."
  [c]
  (let [a  (attr (nth c 1))
        e  (cterm (nth c 0))
        v  (cterm (nth c 2))
        bs (sort (buckets-for (nth c 1) (nth c 2)))]
    (if (= 1 (count bs))
      [(str "*" (first bs) "[" e ", '" a "', " v "]") nil #{}]
      (let [hn (str "at_" (str/replace a #"[^A-Za-z0-9]" "_"))]
        [(str hn "[" e ", " v "]")
         (map #(str hn "[e, v] := *" % "[e, '" a "', v]") bs)
         #{}]))))

;; ── name-match: a configured predicate for ordinary Datalog carriers ──────────
;; A vocabulary may use `(name-match :strategy ?design-name ?fact-name)` in a named carrier
;; `defrelation`. The compiler lowers it to an inline CozoScript filter per this closed table.
(def ^:private name-match-strategies
  "Strategy keyword → (design-term fact-term) → CozoScript boolean filter."
  {:exact            (fn [a b] (str a " == " b))
   ;; the design (canvas) name is the fact (code) name, or a separator-delimited SUFFIX of it —
   ;; separator-agnostic: canvas names use '-', code paths '.', so normalize both to '.' first.
   :qualified-suffix (fn [a b]
                       (let [an (str "regex_replace_all(" a ", '-', '.')")
                             bn (str "regex_replace_all(" b ", '-', '.')")]
                         (str "or(" bn " == " an ", ends_with(" bn ", concat('.', " an ")))")))})

(declare compile-clause compile-clauses dewild)

(def ^:private operators
  "The comparisons, each as CozoScript's infix operator. Both sides are compiled via `cterm`, so a
   literal becomes its NATIVE typed form (`(> ?max 60000)` → `max > 60000`) — compared against the
   stored relations' native leaves. Cozo itself refuses to order two values of unlike types."
  {'= "==" 'not= "!=" '< "<" '> ">" '<= "<=" '>= ">="})

(defn- each?
  "Whether the computed value `c` takes each of what its function answers, `[?x ...]`."
  [c]
  (let [out (second c)] (and (vector? out) (= '... (peek out)))))

(def ^:private values
  "The functions the store computes, name → (arguments) → the CozoScript expression of the answer. The
   store holds no collection, so `count` is told of one only where it is written out or handed in."
  {'count (fn [[x]] (if (or (nil? x) (coll? x)) (str (count x)) (str "length(" (cterm x) ")")))
   'str   (fn [xs] (str "concat(" (str/join ", " (cons "''" (map #(str "to_string(" (cterm %) ")") (remove nil? xs)))) ")"))})

(def ^:private rows-of
  "The functions that answer several values, name → (compiled arguments, the variable each is bound to, a
   name no other clause has) → the CozoScript that finds them."
  {'re-seq   (fn [[pattern s] out _] (str out " in regex_extract(" s ", " pattern ")"))
   ;; one character more than the text has, so that there is a last one to stop before
   'prefixes (fn [[s separator] out own]
               (str own "c = chars(concat(" s ", ' ')), " own "n in int_range(0, length(" own "c)), "
                    out " = from_substrings(slice(" own "c, 0, " own "n)), "
                    "or(" out " == " s ", starts_with(" s ", concat(" out ", " separator ")))"))})

(def gaps
  "What of the condition language is not asked of the store, `{feature why}` (`condition/asks`)."
  (into {:each              (fn [c] (when-not (rows-of (ffirst c)) "the store holds no collection to take apart"))
         :parts             "the store holds no tuple to take apart"
         :set-in-a-variable "a set is written out where it is tested; the store holds none"
         :recursion-given   "the store derives a rule on its own, so one that rests on itself has to bind each parameter"
         :none-at-all       "nothing beside it binds a variable of it, so it would deny the whole model"
         :entity-by-id      (fn [[e]] (when-not (integer? e)
                                        "a node is a handle the query found or was given, found by its id with [?e :entity/id id]"))}
        (for [[f {:keys [answers]}] condition/functions
              :when (not (or (operators f) (values f) ('#{contains? starts-with?} f)))]
          [[:function f] (cond (rows-of f)        (fn [c] (when-not (each? c) "the store holds no collection: take each of its answers, [?x ...]"))
                               (= :value answers) (str "the store does not compute " f)
                               :else              (str "the store has no test " f))])))

(defn- compile-predicate
  "A `(pred args…)` predicate (the content of a `[(…)]` clause) → its CozoScript. A
   comparison is a built-in infix filter; `(contains? #{…} ?v)` is set membership."
  [[op & args]]
  (cond
    ;; what is handed in may be nothing, which no order holds of
    (and ('#{< > <= >=} op) (some nil? args)) "false"
    (operators op)
    (let [said (str (cterm (first args)) " " (operators op) " " (cterm (second args)))]
      ;; ordered against a literal, Cozo reads the matching stretch of the `(a, v)` index, where a value
      ;; of an unlike type is passed over in silence; as an expression it is met, and refused
      (if (or ('#{= not=} op) (every? dvar? args)) said (str "if(" said ", true, false)")))
    ;; (contains? #{a b …} ?v) — set membership → an or of equalities (the set is a LITERAL, not a term)
    (= 'contains? op)
    (str "or(" (str/join ", " (map #(str (cterm (second args)) " == " (clit %)) (first args))) ")")
    (= 'starts-with? op)
    (str "starts_with(" (cterm (first args)) ", " (cterm (second args)) ")")
    ;; (name-match :strategy ?a ?b) — a declarative correspondence bridge → an inline match filter on
    ;; the two bound names (the strategy keyword is a LITERAL selector, not a term)
    (= 'name-match op)
    (if-let [f (name-match-strategies (first args))]
      (f (cterm (second args)) (cterm (nth args 2)))
      (throw (ex-info (str "unknown name-match strategy: " (pr-str (first args))) {:strategy (first args)})))))

(defn- helper-name
  "A unique-within-program name for a `not-join`/`or-join` helper rule, derived from the clause's
   CONTENT (pure — no counter): distinct clauses get distinct names, identical clauses collapse to
   one helper (correct — the program de-dupes rule lines). `prefix` keeps `nj_`/`oj_` apart."
  [prefix c]
  (str prefix (Long/toString (Math/abs (long (hash c))) 36)))

(defn- compile-value
  "A computed value `[(f args…) out]` → its CozoScript. Bound already, or written out, `out` is compared
   with the answer; `[?x ...]` takes each of several. An `out` the value is computed from is compared
   too: bound by the answer, neither could be reached before the other."
  [[[f & args] out :as c]]
  (let [own   (helper-name "v" c)
        to    (if (each? c) (first out) out)
        from? (some #{to} args)
        v     (if (and (dvar? to) (not from?)) (cvar to) (str own "o"))]
    (str (when-not (dvar? to) (str v " = " (clit to) ", "))
         (cond
           (values f)       (str v " = " ((values f) args))
           ;; of nothing there is no answer
           (some nil? args) (str v " = '', false")
           :else            ((rows-of f) (mapv cterm args) v own))
         (when from? (str ", " v " == " (cvar to))))))

(defn- chead
  "A rule-HEAD term → CozoScript: a plain var (`?k` → `k`, a group key) or a count
   (`(count ?v)` → `count(v)`). Cozo aggregates live in rule heads only; plain head vars are the
   group-by keys, and a group of none yields no row."
  [t]
  (if (dvar? t) (cvar t) (str "count(" (cvar (second t)) ")")))

;; ── clause shapes ────────────────────────────────────────────────────────────
(defn- literal-datom?
  "True for a datom clause whose VALUE is a literal — `[?r :rel/kind :calls]` — and for a sort pin
   that lowers to one (`structure/pin-clause` answers by triple for a stored sort, by rule for a
   genus). With the entity free that is a seek on the `(a, v)` index rather than a scan of the
   attribute, which is what `order-expansion` needs to know to open an unanchored body."
  [c]
  (case (condition/form c)
    :pattern (not (dvar? (nth c 2)))
    :is      (if (keyword? (nth c 2))
               (recur (structure/pin-clause (nth c 2) (nth c 1)))
               false)
    false))

(defn- negation? [c] (contains? #{:not :not-join} (condition/form c)))

(defn- needed
  "The variables that have to be bound before `c` is reached: those of a test and of a negation, and what
   a computed value is computed from."
  [c]
  (case (condition/form c)
    (:test :not :not-join) (condition/variables [c])
    :value                 (filter dvar? (rest (first c)))
    ()))

(defn- makes-rows?
  "Whether a rule of the condition `body` makes rows by computing several values from one."
  [body]
  (boolean (some #(and (= :value (condition/form %)) (each? %)) body)))

(defn- bound-by
  "The vars `c` leaves BOUND for the clauses after it — none, for a negation."
  [c]
  (if (negation? c) () (condition/variables [c])))

(defn- plain-rule-call?
  "A positive rule call — the only clause shape inlining touches. `not`/`not-join`/`or-join` are
   left alone: `not (A, B)` is not `not A, B`, and the join helpers already compile to their own
   rules. `is` is handled by the clause compiler.

   A call under a negation therefore stays a rule call. That is a statement about SOUNDNESS — the
   expansion is not equivalent — and no longer doubles as the reason a filtered generator survives
   inside a `not-join`: `inline-index` refuses those outright, so the two decisions agree instead
   of one silently standing in for the other."
  [c]
  (= :call (condition/form c)))

(defn- compile-helper
  "The helper rule `hn` over the variables `vars`, one definition per body of `bodies` → `[call
   lines refs]`. Cozo takes no rule without a column, so one that shares no variable has a constant."
  [hn vars bodies]
  (let [vs    (str/join ", " (map cvar vars))
        parts (map compile-clauses bodies)]
    [(str hn "[" (if (seq vars) vs "1") "]")
     (concat (for [[body] parts]
               (if (seq vars)
                 (str hn "[" vs "] := " body)
                 (str hn "[one] := " body ", one = 1")))
             (mapcat second parts))
     (reduce into #{} (map #(nth % 2) parts))]))

(defn- compile-clause
  "One clause in normal form → `[cozo-fragment extra-rules refs]` (PURE): `extra-rules` are the
   not-join/or-join helper definitions it spawns (uniquely named by content), `refs` the set of rule
   names it CALLS (so the program emits just the reachable rules)."
  [c]
  (case (condition/form c)
    :pattern (compile-datom c)
    :test    [(compile-predicate (first c)) nil #{}]
    :value   [(compile-value c) nil #{}]
    :not     (update (compile-clause (second c)) 0 #(str "not " %))
    :not-join (update (compile-helper (helper-name "nj_" c) (second c) (condition/scopes c)) 0 #(str "not " %))
    :or-join (compile-helper (helper-name "oj_" c) (second c) (condition/scopes c))
    ;; (is ?v <qualified-tag>) — the ns-precise sort pin. Declaration forms resolve the sort
    ;; SYMBOL to its tag at parse (structure/resolve-sorts); here the resolved tag LOWERS
    ;; through the algebra, which owns how a sort is pinned (`structure/pin-clause`). Recursion
    ;; through not/not-join/or-join bodies comes free.
    :is
    (let [[_ v tag] c]
      (when-not (keyword? tag)
        (throw (ex-info (str "(is ?var <qualified-tag>) — a bare sort symbol resolves only in a "
                             "declaration form; evaluated contexts pass the tag: " (pr-str c))
                        {:clause c})))
      (let [sdef (structure/structure-by-tag tag)]
        (when-not sdef
          (throw (ex-info (str "(is …): no structure registered for " tag) {:clause c :tag tag})))
        (when (:relation-element sdef)
          (throw (ex-info (str "(is …): " tag " is a relation element, not a sort: " (pr-str c))
                          {:clause c :tag tag})))
        (compile-clause (structure/pin-clause tag v))))
    :call
    (let [nm (rname (first c))]
      [(str nm "[" (str/join ", " (map cterm (rest c))) "]") nil #{nm}])))

(defn- arrivals
  "`clauses` with each hop taken BACKWARDS to a relation read by one key: where `[?r :rel/to ?t]`
   meets a `?t` already bound and a `?r` that is not, and `[?r :rel/kind k]` stands beside it, the two
   become one `(arrival ?t k ?r)`, a seek on `mirror/arrivals`. Taken separately the first reads every
   relation arriving at `?t` and the second throws most away, and a node's fan-in is not even: a
   function's callers arrive at it as its one container does. Forwards needs none of this, since what
   leaves a node is bounded by what its author wrote."
  [clauses]
  (let [datom?  (fn [c a] (and (= :pattern (condition/form c)) (= a (nth c 1)) (dvar? (nth c 0))))
        kind-of (into {} (for [c clauses :when (and (datom? c :rel/kind) (not (dvar? (nth c 2))))]
                           [(nth c 0) c]))]
    (loop [[c & more :as pending] clauses, bound #{}, spent #{}, out []]
      (cond
        (empty? pending) out
        (spent c)        (recur more bound spent out)
        :else
        (let [r    (when (datom? c :rel/to) (nth c 0))
              kind (when (and r (not (bound r)) (or (bound (nth c 2)) (not (dvar? (nth c 2)))))
                     (kind-of r))]
          (recur more (into bound (bound-by c)) (cond-> spent kind (conj kind))
                 (conj out (if kind (list 'arrival (nth c 2) (nth kind 2) r) c))))))))

(defn- compile-arrival
  "An `(arrival ?t k ?r)` (`arrivals`) as `compile-clause` answers a clause."
  [[_ t k r]]
  [(str "*" (:name mirror/arrivals) "[" (cterm t) ", " (cterm k) ", " (cterm r) "]") nil #{}])

(defn- compile-clauses
  "Compile a seq of where-clauses → `[joined-body extra-rule-lines refs]` (PURE — refs/extras unioned)."
  [clauses]
  (let [rs (mapv #(if (and (seq? %) (= 'arrival (first %))) (compile-arrival %) (compile-clause %))
                 (arrivals clauses))]
    [(str/join ", " (map first rs))
     (mapcat second rs)
     (reduce into #{} (map #(nth % 2) rs))]))

;; ── rule INLINING: a view is a rule, and a rule has no key ────────────────────
;; The same defect the `triple` view had, one level up. A vocab rule (`contains`, `calls`, a
;; single-bodied defrelation) is materialized by Cozo before the join that reads it, and a
;; materialized relation carries no key — so every hop through one degrades to a scan. Measured
;; on brian (898 ns / 10,673 fns / 20,903 call edges), the same `ns-depends` join:
;;
;;   through the emitted rules ......... 123,633 ms
;;   inlined, expansions UNORDERED ..... 305,740 ms   ← inlining alone makes it WORSE
;;   inlined + expansions ORIENTED ......... 1,007 ms
;;
;; Both halves are required. Cozo executes a body largely in WRITTEN ORDER, so the first datom of
;; an expansion decides the hop: `*t_int[r, 'rel/from', a]` with `a` bound is a constrained probe,
;; the same clause with `a` free is a scan of every `rel/from` datom. `order-expansion` therefore
;; re-orients each expanded body against what the preceding clauses have already bound.

(def ^:private inline-max-depth
  "How deep a rule call expands. Bounds pathological or mutually-recursive single-body rules
   without a cycle analysis — at the cap the call is simply left as a rule call."
  6)

(def ^:private inline-max-clauses
  "Expansion size ceiling. Past this a call stays a rule call rather than flooding the body."
  48)

(defn- subst-form
  "Simultaneous variable substitution through `form` (one walk, so a var never re-substitutes).
   A form's metadata is kept: it is how a refusal knows which written clause an expansion came
   from (`mark`)."
  [form m]
  (cond
    (and (symbol? form) (contains? m form)) (m form)
    (vector? form) (cond-> (mapv #(subst-form % m) form) (meta form) (with-meta (meta form)))
    (seq? form)    (cond-> (apply list (map #(subst-form % m) form)) (meta form) (with-meta (meta form)))
    (coll? form)   (walk/postwalk-replace m form)
    :else          form))

(defn- filtered-generator?
  "True when `body` FILTERS on a var its head does not expose — a rule that generates a cross
   product and cuts it down. Only top-level predicates count: one inside a `not`/`not-join`
   constrains that negation's own scope, not the rows the rule yields."
  [params body]
  (let [head (set params)]
    (boolean (some #(and (= :test (condition/form %)) (not-every? head (condition/variables [%]))) body))))

(defn ^:private ^{:malli/schema [:=> [:cat :any] :any]}
  inline-index
  "The vocab rules that are INLINABLE — `rule-name → {:params :body}`. A rule qualifies when it
   has exactly ONE definition (a multi-bodied head is a union or a recursion, which must
   materialize), its head args are distinct plain vars (no aggregate heads), and its body neither
   makes rows (`makes-rows?`) nor FILTERS on a var the head hides. Purely a datalog-level analysis of the rule forms, so it needs
   no compilation and can be built before the compiled index.

   ⚠ THAT LAST CLAUSE IS THE COMPANION TO THE INVARIANT ABOVE, one level up: that one says how to
   compile an inlined rule, this says when not to inline one at all. A rule filtering only on head
   vars is a genuine VIEW — folding it costs nothing, and the win the invariant measures is the
   whole reason inlining exists. A rule filtering on INTERIOR vars is a generator with a
   selectivity: its cross product is what the filter cuts down, and inlining lifts that product
   inside whatever join the call site sits in, where it is paid once per row instead of once.
   Measured on brian, a band's `in-band` — 121 prefixes × 904 namespaces cut to 1,070 rows —
   inlined twice into a 3,273-edge namespace-dependency join cost 27.1s against 4.1s left as a
   rule; ~85% of the law was the fold. It is untouched by any index, because the rows are computed
   rather than stored."
  [rules]
  (into {} (for [[nm defs] (group-by #(rname (ffirst %)) rules)
                 :when (= 1 (count defs))
                 :let  [[head & body] (first defs)
                        args (vec (rest head))]
                 :when (and (seq args) (every? dvar? args) (apply distinct? args)
                            (not (makes-rows? body))
                            (not (filtered-generator? args body)))]
             [nm {:params args :body (vec body)}])))

(defn- expand-call
  "One rule call → its substituted body, expanded transitively (depth-capped). Non-param body
   vars are renamed per call site (`?i<n>_<k>`) so two expansions in one body never collide.
   Returns `[clauses n']`, or nil when the call is not inlinable / too deep / too large."
  [c idx depth n]
  (when (and (plain-rule-call? c) (< depth inline-max-depth))
    (when-let [{:keys [params body]} (get idx (rname (first c)))]
      (let [args (vec (rest c))]
        (when (and (= (count args) (count params)) (every? #(or (dvar? %) (not (coll? %))) args))
          (let [inner (into [] (comp (mapcat condition/terms) (filter dvar?) (remove (set params)) (distinct))
                            (condition/every-clause body))
                fresh (into {} (map-indexed (fn [i v] [v (symbol (str "?i" n "_" i))]) inner))
                sub   (merge fresh (zipmap params args))
                body* (mapv #(subst-form % sub) body)]
            (loop [pending body*, out [], n (inc n)]
              (cond
                (empty? pending)                 [out n]
                (> (count out) inline-max-clauses) [(into out pending) n]
                :else
                (let [[c* & more] pending]
                  (if-let [[cs n*] (expand-call c* idx (inc depth) n)]
                    (recur (vec more) (into out cs) n*)
                    (recur (vec more) (conj out c*) n)))))))))))

(defn- order-expansion
  "Order an expanded body so each clause runs as constrained as it can be: repeatedly take the
   clause sharing the most vars with what is already bound, earliest-first on ties. This is the
   half that matters — see the measurements above.

   Re-ordering is SAFE for a `not` landing ahead of the clauses that bind it: Cozo does its own
   binding analysis over the whole body rather than positionally (measured — `not *t_bool[e,…],
   *t_str[e, 'entity/name', n]` answers exactly as the reverse order does). It is not HARMLESS,
   because this loop is positional even where Cozo is not: a clause taken is a clause whose vars
   count as bound from then on, and a negation binds nothing. Taken early it seeds `bound` with
   vars nobody has produced, and every later clause is scored against them — `[?r :rel/to ?t]`
   chosen as a probe on a `?t` that is still free, which is the scan this function exists to
   avoid. Measured on fukan's own model, the signature-agreement law: 258ms → 744ms. So a negation
   is held back until what it mentions is bound, exactly as a predicate is, and it is judged on
   what its siblings can see (`condition/variables`) — a `not-join`'s private vars are nobody's
   business but its helper's.

   It is NOT safe for a PREDICATE. That analysis covers relational atoms; a predicate compiles
   to an expression, and one evaluated before its argument is bound fails outright
   (`starts_with(n, p)` ahead of what binds `p`: \"'starts_with' requires strings or bytes\"); so
   does a computed value. Either is therefore held back until every var it is of is bound (`needed`),
   falling back to written order when
   no such clause remains (a predicate over vars an OUTER clause binds later can only go last).

   `assumed` names vars to ORDER against without treating them as bound — the head vars of a rule
   whose caller is expected to supply them. They pull the clauses that constrain them forward,
   which is the whole point, but they must not license a predicate: the caller's binding is Cozo's
   business, and a `starts_with` emitted ahead of what this body binds fails outright.

   TIES are broken before written order gets a say, because written order is the author's and the
   author was writing logic, not a plan. Two breaks, in this order, both measured on brian:

   A var this body HAS bound outranks one a caller MAY bind. An assumed var is a bet — it pays
   only when the call site binds it, and a rule read under a `not` is evaluated whole, with
   nothing bound at all. Scoring the two alike let `[(declared-dep ?fr ?tr) (reg-within ?fr ?fa)
   (reg-within ?tr ?ta) (may-depend ?fa ?ta)]` keep its written order: the second `reg-within`
   tied with the `may-depend` hop on one var each, won on position, and the body opened with a
   cross product the hop then cut to four rows. With an 11,044-row `reg-within` that is 122M pairs
   and did not finish in ten minutes; the hop taken first — a chain, no product — is 773ms.

   A LITERAL outranks nothing. A datom with a literal value is an `(a, v)` index seek; the same
   attribute with both ends free is a scan of every datom carrying it. So an expansion that shares
   no var with what precedes it — `(interior ?owner ?interior)` after a join that binds neither —
   must open on its `:rel/kind`, not on the `:rel/from` that happens to be written first: one row
   against every relation in the model, per row of the join it landed in (52.9s → 1.9s).

   Both are TIE-breaks and deliberately no more: the var count still decides first, so an ordering
   the var count already settled is exactly what it was.

   One place is no tie: a body that has rows, where no clause left shares a var with them. What comes
   next is a product, so its opening clause is paid once per row, and an assumed var is too weak a bet
   to open it on. There the literal decides first. `[(injects ?ns) (registers ?_s ?r)]`, read under a
   `not`, opened its second half on `:rel/to ?r` because `?r` is of the head: 399 namespaces by 172,506
   edges on brian, 74 s. Opened on its `:rel/kind` it is 23 ms."
  ([clauses bound] (order-expansion clauses bound #{}))
  ([clauses bound assumed]
   (loop [pending (vec clauses), bound bound, out []]
     (if (empty? pending)
       out
       (let [ready? (fn [i] (every? bound (needed (pending i))))
             scored (into bound assumed)
             idxs   (range (count pending))
             usable (filterv ready? idxs)
             pool   (if (seq usable) usable (vec idxs))
             apart? (and (seq bound)
                         (not-any? #(some bound (condition/variables [(pending %)])) pool))
             score  (fn [i] (let [c (pending i), vs (condition/variables [c])
                                  literal (if (literal-datom? c) 1 0)
                                  shared  (count (filter scored vs))]
                              (if apart?
                                [literal shared 0]
                                [shared (count (filter bound vs)) literal])))
             best   (reduce (fn [b i] (if (pos? (compare (score i) (score b))) i b))
                            (first pool) (rest pool))
             c      (pending best)]
         (recur (into (subvec pending 0 best) (subvec pending (inc best)))
                (into bound (bound-by c))
                (conj out c)))))))

(defn ^:private ^{:malli/schema [:=> [:cat :any :any] :any]}
  inline-clauses
  "Source-to-source: expand every inlinable rule call in `clauses` into its body, each expansion
   oriented against the vars the preceding clauses have already bound. Clause order as WRITTEN is
   otherwise preserved — only the interior of an expansion is re-ordered, so an author's negation
   and predicate placement still hold."
  [clauses idx]
  (if (empty? idx)
    (vec clauses)
    (loop [pending (vec clauses), bound #{}, n 0, out []]
      (if (empty? pending)
        out
        (let [[c & more] pending]
          (if-let [[cs n*] (expand-call c idx 0 n)]
            (let [cs* (order-expansion cs bound)]
              (recur (vec more) (into bound (mapcat bound-by cs*)) n* (into out cs*)))
            (recur (vec more) (into bound (bound-by c)) n (conj out c))))))))

(defn- compile-rule
  "A rule `[(head args…) body…]` in normal form → `[def-lines refs]`: the head line and any
   not-join/or-join helpers its body spawned, plus the rule names its body calls (PURE). A head arg
   may be a count (see `chead`).

   The body is ORIENTED AGAINST ITS OWN HEAD VARS — the same transform `inline-clauses` applies to
   an expansion, for the same reason and with the other side of the call in mind. A rule that
   survives to be emitted is one the compiler could not fold away, and Cozo evaluates such a call
   under the caller's bindings; so the head args are what a call site can be expected to have
   bound, and a body whose first clause ignores them opens with an unconstrained scan repeated per
   binding. Measured on brian: the `fulfils` derivation, whose satisfier definition is authored
   leading with a `[?r :rel/from _]` that binds neither head var, cost 175.4s as the second
   definition of the namespace-dependency graph and 0.09s with the clause binding `?a` moved
   first — the same 27 rows.

   Orienting is the whole transform; HOISTING the call is not the answer and was measured to be
   the opposite of one. Cozo restricts a rule call by the caller's bindings, so moving a call to
   the front of its body removes the restriction: doing that globally took fukan's own 93 laws
   from 0.87s to 236s.

   ONE THAT MAKES ROWS (`makes-rows?`) IS DERIVED ONCE. The same restriction would compute its rows
   again for each value a caller has bound: every name above every namespace, for each of 1,500
   prefixes. Cozo never rewrites a rule that aggregates, so its rows go through one that counts, the
   count read by nobody, and are looked up there."
  [[head & body] inl]
  (let [clauses (order-expansion (cond-> body inl (inline-clauses inl)) #{} (set (filter dvar? (rest head))))
        [bodystr extra refs] (compile-clauses clauses)
        nm      (rname (first head))
        params  (map chead (rest head))
        head-of (fn [nm params] (str nm "[" (str/join ", " params) "] := "))]
    [(into (if (and (makes-rows? body) (seq params) (every? dvar? (rest head)))
             [(str (head-of (str "once_" nm) (concat params [(str "count(" (first params) ")")])) bodystr)
              (str (head-of nm params) "once_" nm "[" (str/join ", " (concat params ["_n"])) "]")]
             [(str (head-of nm params) bodystr)])
           extra)
     refs]))

;; ── the vocab-rule index + reachability closure ───────────────────────────────
(def ^:private language
  "What `lexicon.condition` reads a condition under here: the test the kernel has beside the language's
   own, and the store's `gaps`."
  {:functions {'name-match {:answers :test :takes [:any :any :any]}}
   :gaps gaps})

;; ── a rule stands alone ──────────────────────────────────────────────────────
;; In the language a `-join`, or a rule, may take a variable as bound outside: an alternative may only
;; test. The store derives a helper on its own, so what is given has to be found inside it: the clauses
;; around it that bind the variable are said again within.

(defn- binders
  "The clauses of `before` that bind the variables `wanted`, and what those need in turn, every variable
   but the `shared` ones renamed: said again in a scope that has its own."
  [rules before wanted shared]
  (let [found (loop [[c & more] (rseq (vec before)), wanted (set wanted), out ()]
                (cond
                  (or (nil? c) (empty? wanted)) out
                  (some wanted (condition/binds [c] rules))
                  (let [binds (condition/binds [c] rules)]
                    (recur more (into (reduce disj wanted binds) (remove binds) (condition/variables [c])) (cons c out)))
                  :else (recur more wanted out)))
        again (into {} (for [v (condition/variables found) :when (not (some #{v} shared))]
                         [v (symbol (str "?_g" (subs (name v) 1)))]))]
    (mapv #(subst-form % again) found)))

(defn- given-call?
  "Whether `c` calls a rule that must be given a parameter."
  [rules c]
  (and (= :call (condition/form c)) (boolean (seq (:needs (rules (first c)))))))

(defn- said-for
  "What each definition of the rule that `c` calls says of its arguments, a definition's own variables
   named for the call: it may call such a rule again."
  [rules c]
  (let [own (fn [v] (symbol (str (helper-name "?_c" c) "_" (subs (name v) 1))))]
    (for [{:keys [params body]} (:definitions (rules (first c)))
          :let [inner (remove (set params) (distinct (filter dvar? (mapcat condition/terms (condition/every-clause body)))))
                subst (merge (zipmap inner (map own inner)) (zipmap params (rest c)))]]
      (mapv #(subst-form % subst) (dewild body)))))

(defn- as-alternatives
  "Call `c` of a rule that must be given a parameter, as an `or-join` of its definitions."
  [rules c]
  (first (condition/made-from c
           [(apply list 'or-join (filterv dvar? (distinct (rest c))) (map #(list* 'and %) (said-for rules c)))])))

(defn- as-clauses
  "Call `c` of a rule that must be given a parameter, as clauses beside its own: what the one definition
   says, or an `or-join` of several."
  [rules c]
  (let [[one & more] (said-for rules c)]
    (if more [(as-alternatives rules c)] (condition/made-from c one))))

(defn- takes-given?
  "Whether `-join` `c` shares a variable that one of its conditions does not bind."
  [rules c]
  (and (#{:not-join :or-join} (condition/form c))
       (some #(not-every? (condition/binds-alone % rules) (second c)) (condition/scopes c))))

(defn- values-last
  "`clauses` in the order written, but that where any computes a value, each comes only once what it
   needs is bound, where another can bind it: Cozo binds a relation's variables whatever the order, and
   not those of an expression."
  [clauses]
  (if (not-any? #(= :value (condition/form %)) (condition/every-clause clauses))
    clauses
    (loop [pending (vec clauses), bound #{}, out []]
      (if (empty? pending)
        out
        (let [i (or (first (keep-indexed (fn [i c] (when (every? bound (needed c)) i)) pending)) 0)
              c (pending i)]
          (recur (into (subvec pending 0 i) (subvec pending (inc i))) (into bound (bound-by c)) (conj out c)))))))

(defn- standing-alone
  "`clauses` (in normal form) with each `-join` inside holding what binds the variables it is given.
   `around` are the clauses before them that share their variables.

   A negation's own clauses may come in an order that counts on what surrounds it; one with a `-join`
   inside that is given something is read again with nothing given."
  ([rules clauses] (standing-alone rules clauses []))
  ([rules clauses around]
   (reduce
    (fn [out c]
      (let [before (into (vec around) out)]
        (if (given-call? rules c)
          (into out (standing-alone rules (as-clauses rules c) before))
          (conj out
                (condition/with-scopes c
                  (for [s (condition/scopes c)]
                    (if (= :not (condition/form c))
                      ;; a `not` is of one clause
                      (standing-alone rules (mapv #(if (given-call? rules %) (as-alternatives rules %) %) s) before)
                      (let [given (remove (condition/binds-alone s rules) (second c))
                            whole (into (binders rules before given (second c)) s)]
                        (standing-alone rules
                                        (if (some #(or (given-call? rules %) (takes-given? rules %)) (condition/every-clause whole))
                                          (:clauses (condition/check whole (assoc language :rules rules :find (second c))))
                                          whole))))))))))
    [] (values-last clauses))))

(defn- definitions
  "The rules `nms` of `rules` (`condition/check-rules`) in normal form, as `[(name ?a ..) clause ..]`,
   each `_` a variable (`dewild`), so one folded into another still reads any value there, and each
   helper `standing-alone`."
  [rules nms]
  (vec (for [nm nms, {:keys [params body]} (:definitions (rules nm))]
         (into [(apply list nm params)] (standing-alone rules (dewild body))))))

(def ^:private vocabulary-cache
  (db/cache! ::vocabulary
             {:scope :vocabulary
              :key   "the vocabulary generation"
              :bound 2
              :doc   "the vocabulary's rules read into normal form, with what is wrong with any"}))

(defn- vocabulary
  "The vocabulary's rules read: `:authored`, the set of them as written, `:rules`, as
   `condition/check-rules` answers them, and `:refused`, `{name exception}` for each with a
   definition that is no condition or asks for what the store does not answer."
  []
  (db/cached vocabulary-cache (structure/vocabulary-generation)
    (fn []
      (let [authored (structure/vocab-rules)
            {:keys [rules problems]} (condition/check-rules authored language)]
        {:authored (set authored)
         :rules    rules
         :refused  (update-vals (group-by :rule problems)
                                #(try (condition/refuse! %) (catch clojure.lang.ExceptionInfo e e)))}))))

(defn- read-rules
  "The caller's `extra` rules read beside the vocabulary's: `:rules`, all there are to call, and
   `:extra`, the definitions the vocabulary does not have already, with those of a closure they or
   `where` call. Refused with the first problem of any: a rule handed in is a rule meant."
  [{:keys [authored rules]} extra where]
  (let [extra (vec (remove authored extra))
        read  (fn [rules defs]
                (if (empty? defs)
                  (or rules {})
                  (let [read (condition/check-rules defs (assoc language :rules rules))]
                    (condition/refuse! (:problems read))
                    (:rules read))))
        given    (read rules extra)
        closures (condition/closures given (into (vec where) (mapcat rest) extra))
        all      (read given closures)]
    {:rules all
     :extra (vec (for [nm (distinct (map ffirst (into extra closures)))
                       d  (drop (count (:definitions (rules nm))) (definitions all [nm]))]
                   d))}))

(defn- compile-into
  "The compiled index `idx` with the rules `defs` (in normal form) folded in under the inline index
   `inl`: `rule-name → {:lines :refs}`, a rule's definitions merged, or `{:refused exception}` for one
   that does not compile."
  [idx defs inl]
  (reduce (fn [idx [[nm] :as rule]]
            (let [n (rname nm)]
              (if (:refused (idx n))
                idx
                (try
                  (let [[lines refs] (compile-rule rule inl)]
                    (-> idx
                        (update-in [n :lines] (fnil into []) lines)
                        (update-in [n :refs] (fnil into #{}) refs)))
                  (catch clojure.lang.ExceptionInfo e (assoc idx n {:refused e}))))))
          idx defs))

(defn- compile-vocab-index
  "The compile `vocab-index` caches — the vocabulary's rules folded into `rule-name → {:lines :refs}`,
   or `{:refused exception}` for one that is no condition or does not compile."
  []
  (let [{:keys [rules refused] :as read} (vocabulary)
        kept (definitions rules (remove refused (keys rules)))
        inl  (inline-index kept)]
    (-> (reduce-kv (fn [idx nm e] (assoc idx (rname nm) {:refused e})) {} refused)
        (compile-into kept inl)
        ;; carried on the index, all `compile-body` needs of the vocabulary; the keys
        ;; are keywords and rule names are strings, so neither can shadow a rule. `::rules` is the
        ;; rules in normal form — a scope with rules of its own rebuilds the inline index over the
        ;; MERGED set, which is the only way to tell a caller's addition to a rule from a rule of
        ;; its own.
        (assoc ::inline inl ::rules kept ::vocabulary read))))

(declare held-index)

(def ^:private vocab-index-cache
  (db/cache! ::vocab-index
             {:scope :vocabulary
              :key   "the vocabulary generation and the attr→bucket map in force: the rules come from the vocabulary, the stored relation each clause reads from the db's buckets"
              :bound 4
              :doc   "the compiled rule index — 86% of a trivial query's cost, when it was compiled per query"}))

(defn ^{:malli/schema [:=> [:cat] :any]}
  vocab-index
  "The compiled index of the always-injected vocab rules — `rule-name → {:lines [cozo-defs]
   :refs #{names it calls}}`, a rule's multiple definitions merged, one that cannot be asked holding
   why (`:refused`).

   Under `with-held` the index is the one programs over those held relations compile against
   (`held-index`): every rule that had folded a held relation in reads its stored rows instead.

   Kept in the vocabulary scope (`vocab-index-cache`), keyed on the vocabulary generation and the
   bucket map: registering a structure or a correspondence bumps the generation,
   and a db whose buckets differ compiles its own, so a stale index cannot be served — and a
   process holding a few models keeps an index for each rather than trading one for another."
  []
  (held-index (db/cached vocab-index-cache [(structure/vocabulary-generation) *attr-buckets*] compile-vocab-index)))

(def ^:dynamic *held*
  "rule-name → `{:rel :arity}` for the derived relations HELD on the db being queried: evaluated
   once into a stored relation (`hold!`), so a program that reaches one reads its rows instead of
   deriving them again. Bound by `with-held`; nil everywhere else.

   Why it exists: every `q` is a program of its own, and Cozo evaluates the rules a program holds
   from nothing each time. A reading that asks forty questions of one stratified calculus — the
   fabric's `liveness` report — paid for `wanted`, `met` and the realization join forty times
   over; held, it pays once."
  nil)

(defn- inlined-names
  "The rule names compiling `rule` under `inl` may fold into it: the plain rule calls of its body
   that `inl` inlines, and theirs, transitively. An over-approximation (depth and size caps are
   ignored) — it is used to choose what to compile again, where too many costs only time."
  [[_ & body] inl]
  (loop [seen #{}, todo (vec (keep #(when (plain-rule-call? %) (rname (first %))) body))]
    (if-let [n (peek todo)]
      (let [todo (pop todo)]
        (if (or (seen n) (not (contains? inl n)))
          (recur seen todo)
          (recur (conj seen n)
                 (into todo (keep #(when (plain-rule-call? %) (rname (first %))) (:body (inl n)))))))
      seen)))

(def ^:private held-index-cache
  (db/cache! ::held-index
             {:scope :vocabulary
              :key   "the base index (by value) and the names held"
              :bound 8
              :doc   "the index programs compile against while relations are held: each rule that folded a held relation in, compiled again to read its rows"}))

(defn- held-index
  "`index` as programs over the relations `*held*` names must compile it: every vocabulary rule
   that inlined a held relation compiled again with that relation left a call, so the closure
   reaches the stored rows (`held-line`) instead of the derivation folded in at index time. The
   index itself is compiled with nothing held; without this, a held relation with one definition
   was read by no program — each derived it again. Rules that inlined no held name are shared
   unchanged. Kept in the vocabulary scope on the base index and the held names."
  [index]
  (let [hs  (set (keys *held*))
        inl (::inline index)]
    (if (not-any? #(contains? inl %) hs)
      index
      (db/cached held-index-cache [index hs]
        (fn []
          (let [inl'     (reduce dissoc inl hs)
                touched  (into #{} (comp (filter #(some hs (inlined-names % inl)))
                                         (map #(rname (ffirst %))))
                               (::rules index))
                defs     (filter #(touched (rname (ffirst %))) (::rules index))]
            (compile-into (assoc (reduce dissoc index touched) ::inline inl') defs inl')))))))

(defn- held-line
  "The rule definition a held relation compiles to: a read of the stored relation holding it."
  [nm {:keys [rel arity]}]
  (let [vs (str/join ", " (map #(str "h" %) (range arity)))]
    (str nm "[" vs "] := *" rel "[" vs "]")))

(defn- closure
  "The set of vocab-rule names reachable from `seeds` through the index's `:refs`. A HELD name is
   reached but not walked through: its rows are stored, so what it calls is not needed. Reaching a
   rule that cannot be asked throws why."
  [index seeds]
  (loop [seen #{}, todo (vec seeds)]
    (if-let [n (peek todo)]
      (let [todo (pop todo)]
        (cond
          (seen n)                   (recur seen todo)
          (contains? *held* n)       (recur (conj seen n) todo)
          (not (contains? index n))  (recur seen todo)
          (:refused (index n))       (throw (:refused (index n)))
          :else                      (recur (conj seen n) (into todo (:refs (index n))))))
      seen)))

(defn- dewild
  "Replace each `_` placeholder in `form` with a UNIQUE fresh `?_wN` variable (PURE — a threaded
   counter). Datalog `_` means 'any value, don't bind', but Cozo has no discard wildcard, and
   reusing ONE var for every `_` would wrongly JOIN those positions. Counter restarts per call, so
   `_`s stay distinct within the form; each compiled scope (the where, each rule) is dewilded
   separately, and Cozo rule vars are rule-local, so no cross-scope name need match."
  [form]
  (letfn [(go [x n]
            (cond
              (= '_ x)    [(symbol (str "?_w" n)) (inc n)]
              (vector? x) (let [[items n'] (reduce (fn [[acc n] e] (let [[e' n'] (go e n)] [(conj acc e') n']))
                                                   [[] n] x)]
                            [(cond-> items (meta x) (with-meta (meta x))) n'])
              (seq? x)    (let [[items n'] (reduce (fn [[acc n] e] (let [[e' n'] (go e n)] [(conj acc e') n']))
                                                   [[] n] x)]
                            [(cond-> (apply list items) (meta x) (with-meta (meta x))) n'])
              :else       [x n]))]
    (first (go form 0))))


(defn ^{:malli/schema [:=> [:cat :any :any :any :any] :any]}
  compile-body
  "Compile `where` (a seq of clauses) + caller-supplied `extra-rules` (datalog rules) into
   `[rule-lines body-str]`: the vocab rules in the reference closure, then the extra rules,
   then any not-join/or-join helpers (deduped), and the joined where body. Shared by the
   law engine (`compile-law`) and `q`. PURE. Both are read first (`lexicon.condition`), `outer-vars`
   (find vars / law offenders) being what the where must bind; what is wrong is refused, naming the
   clause. `_` wildcards are expanded per scope."
  [where extra-rules index outer-vars]
  (let [{:keys [rules extra]} (read-rules (::vocabulary index) extra-rules where)
        {:keys [clauses problems]} (condition/check where (assoc language :rules rules :find outer-vars))
        _     (condition/refuse! problems)
        ;; Inlinability is decided over the rules IN SCOPE — the caller's own merged with the
        ;; vocab's. A name the caller ADDS a definition to then has two and stops being a view, so
        ;; the call reaches both (a test fixture's `:pair` slot beside a `%`-supplied `pair` is how
        ;; this surfaced). With no rules of its own the scope IS the vocabulary's, whose index was
        ;; built once with it.
        ;; A HELD name is never inlined: its rows are stored, and folding its body back in is
        ;; deriving it again in every program that reaches it — the cost holding exists to remove.
        inl   (cond-> (if (seq extra) (inline-index (concat extra (::rules index))) (::inline index))
                *held* (#(reduce dissoc % (keys *held*))))
        ;; a held relation's definitions are its stored rows: a `%` rule defining it is not compiled
        index (compile-into index (remove #(contains? *held* (rname (ffirst %))) extra) inl)
        [body helpers refs] (compile-clauses (inline-clauses (standing-alone rules (dewild clauses)) inl))
        lines (mapcat #(if-let [h (get *held* %)] [(held-line % h)] (:lines (index %))) (closure index refs))]
    [(distinct (concat lines helpers)) body]))

(def ^:private attr-bucket-cache
  (db/cache! ::attr-buckets
             {:scope :snapshot
              :key   "the db's snapshot id"
              :bound 4
              :doc   "which stored relation holds each attribute — read once per snapshot, not once per query"}))

(defn ^{:malli/schema [:=> [:cat :CozoDb] :any]}
  buckets-of
  "`attr-buckets` for `cdb`, kept per snapshot (`db/snapshot-id`).

   The snapshot, not the handle: a handle keeps its identity across `mirror/insert-datoms`, and an
   index that predates a write is not merely slow. An attribute it has never seen falls back to
   the three-way union, which is correct; an attribute it files under ONE bucket, then written at
   another type, compiles to a read of the old bucket alone — the new datoms are silently absent
   from every answer."
  [cdb]
  (db/cached attr-bucket-cache (db/snapshot-id cdb) #(attr-buckets cdb)))

;; ── the general query runner ──────────────────────────────────────────────────
(defn- split-query
  "Parse `[:find …find… :in …in… :where …clauses…]` → {:find :in :where}. `:in` defaults
   to `[$]`."
  [query]
  (loop [section nil, acc {:find [] :in '[$] :where []}, [x & more] query]
    (cond
      (nil? x)        acc
      (= :find x)     (recur :find (assoc acc :in '[$]) more)  ; reset default :in until/unless seen
      (= :in x)       (recur :in (assoc acc :in []) more)
      (= :where x)    (recur :where acc more)
      :else           (recur section (update acc section (fnil conj []) x) more))))

(defn- collection-find?
  "True when the find spec is `[[?v ...]]` — a single find element that is a `[?v …]` vector."
  [find]
  (and (= 1 (count find)) (vector? (first find)) (= '... (last (first find)))))

(defn- find-vars [find]
  (if (collection-find? find) [(first (first find))] (vec find)))

(defn- bind-inputs
  "Pair the `:in` spec (after the implicit `$`) with `inputs`: a `%` entry consumes a rules
   vector; a `?name` entry consumes a param value (→ a {?name value} substitution map).
   Returns {:rules :subst}."
  [in inputs]
  (loop [[i & in-more] (remove #{'$} in), [v & v-more] inputs, rules nil, subst {}]
    (cond
      (nil? i) {:rules rules :subst subst}
      (= '% i) (recur in-more v-more v subst)
      :else    (recur in-more v-more rules (assoc subst i v)))))

(defn- lookup-ref?
  "A lookup-ref `[attr val]` (an attribute keyword + a value)."
  [v] (and (vector? v) (= 2 (count v)) (keyword? (first v))))

(defn- resolve-lookup
  "Resolve a lookup-ref `[attr val]` to its NATIVE (Int) eid by reading the typed bucket `val`'s
   type lands in (the `entity/id` lookups carry string ids → t_str). Returns nil for no match.
   Native, not stringified: a string eid would compile to a QUOTED literal and never match the
   Int subject column."
  [cdb [attr val]]
  (let [a (subs (str attr) 1)
        [rel cv] (cond
                   (boolean? val) ["t_bool" val]
                   (integer? val) ["t_int" val]
                   (keyword? val) ["t_str" (subs (str val) 1)]
                   :else          ["t_str" val])]
    (ffirst (db/q cdb (str "?[e] := *" rel "[e, '" a "', v], v == $v") {:v cv}))))

(defn- resolve-param
  "A query `:in` scalar param → the value substituted into the where body: a lookup-ref is
   resolved to its native eid, one that finds nothing to a handle no node has; any other scalar
   passes through unchanged."
  [cdb v] (if (lookup-ref? v) (or (resolve-lookup cdb v) -1) v))

(defn- substitute
  "`where` with the inputs `subst` in place of their variables, each clause keeping what its author
   wrote (`condition/written`). A helper joined on an input is joined on a value, so the join drops it."
  [where subst]
  (->> (condition/rewrite #(first (condition/made-from % [%])) where)
       (mapv #(subst-form % subst))
       (condition/rewrite (fn [c]
                            (if (#{:not-join :or-join} (condition/form c))
                              (with-meta (apply list (first c) (filterv dvar? (second c)) (drop 2 c)) (meta c))
                              c)))))

(defn- run
  "Run the compiled `program`. What a condition gets wrong was refused before it was compiled; what
   the engine still refuses is about the values it met, or about this compiler. Rethrown as plain
   text, the engine's code and message and nothing of the script, both kept as data."
  [db program]
  (try (db/q db program)
       (catch clojure.lang.ExceptionInfo e
         (let [{:keys [code message help]} (ex-data e)]
           (throw (if code
                    (ex-info (str "The engine refused this query (" code "): " message (when help (str ". " help)))
                             ;; an expression fails only on a value it does not take
                             (cond-> {:code code :engine-message message}
                               (= "eval::throw" code) (assoc :refused :unlike)))
                    e))))))

(declare compiled)

(defn- note-held-reads!
  "Count, in the stats' `:held-reads`, each held relation `program` reads — the measure of whether
   holding pays: a held relation no program reads was derived for nothing."
  [program]
  (doseq [[nm {:keys [rel]}] *held*
          :when (str/includes? program (str "*" rel "["))]
    (db/record! [:held-reads nm] (fnil inc 0))))

(defn ^{:malli/schema [:=> [:cat :any :CozoDb [:* :any]] :any]}
  q
  "Run datalog `query` over the Cozo db `db`: the compiled datalog subset fukan uses —
   relation/collection finds, `:in` of `$` + optional `%` rules + scalar params incl.
   `[attr val]` lookup-refs. Top-level `(path ?from E ?to)` clauses are expanded
   after scalar substitution, so path endpoints may be query inputs. EIDS come back as opaque
   NATIVE (Int) handles; leaf values in their real Int/String/Bool type. A relation find
   returns a SET of tuples; a collection find a distinct vector.

   A query that is no condition, or asks for what the store does not answer (`gaps`), throws a
   sentence naming the clause as it was written; its `:refused` says why."
  [query db & inputs]
  (let [{:keys [find program]} (db/clocked [:queries :compile-ms] #(compiled query db inputs))
        _    (when (and *held* (db/stats?)) (note-held-reads! program))
        rows (run db program)]
    (if (collection-find? find)
      (vec (distinct (map first rows)))
      (set rows))))

(defn- compiled
  "`query` compiled against `db` with `inputs`: its `:find` and its CozoScript `:program`."
  [query db inputs]
  (let [{:keys [find in where]} (split-query query)
        {:keys [rules subst]}   (bind-inputs in inputs)
        subst   (update-vals subst #(resolve-param db %))
        ;; scalar params bind only the WHERE-body's vars; a `%` rule's vars are head-scoped
        ;; and never close over query `:in` inputs — substituting a scalar into a rule would
        ;; corrupt its head (e.g. a shared name like `?op`), so the rules are passed verbatim.
        ;; a slot is read as the store holds it (`attribute/resolve-clauses`)
        rules   (mapv #(attribute/resolve-rule structure/structure-by-tag %) rules)
        where   (structure/expand-clauses (attribute/resolve-clauses structure/structure-by-tag (substitute where subst)))
        [rule-lines body]
        (binding [*attr-buckets* (buckets-of db)]
          (compile-body where rules (vocab-index) (find-vars find)))
        head    (str/join ", " (map cvar (find-vars find)))]
    {:find find :program (str (str/join "\n" rule-lines) "\n?[" head "] := " body)}))

;; ── held relations: a derived relation evaluated once, read by every later query ──────────────

(def ^:private arities-cache
  (db/cache! ::arities
             {:scope :vocabulary
              :key   "the vocabulary generation"
              :bound 2
              :doc   "each vocabulary relation a hold can store, with its head arity — read off the whole vocabulary, once"}))

(defn- arities
  "rule symbol → the head arity every vocabulary definition of it shares, for every relation a
   hold can store: none with an aggregate head, which is no set of rows to hold."
  []
  (db/cached arities-cache (structure/vocabulary-generation)
             (fn [] (into {}
                          (for [[sym rules] (group-by ffirst (structure/vocab-rules))
                             :let  [heads (map (comp rest first) rules)]
                             :when (and (seq (first heads)) (apply = (map count heads))
                                        (every? #(every? dvar? %) heads))]
                         [sym (count (first heads))])))))

(defn- arity-of
  "The head arity every vocabulary definition of the rule `sym` shares — nil when it has none, or
   an aggregate head, which is no set of rows to hold."
  [sym]
  (get (arities) sym))

(defn ^{:malli/schema [:=> [:cat :CozoDb [:sequential :symbol]] :map]}
  hold!
  "Evaluate each vocabulary relation of `syms`, in order, into a stored relation of `db`, and
   return what `*held*` is bound to so queries read them: `{rule-name {:rel :arity}}`. Each is
   evaluated with the ones before it already held, so a list in dependency order derives each
   stratum once. Release them with `release!` (`with-held` does both).

   Under `db/with-stats` each relation's cost is recorded in the stats' `:held` — `{:relation :ms
   :rows}`, its derivation's wall clock and the rows it holds — at the price of one count per
   relation, paid only when collecting.

   Holding changes what a query costs, never what it answers: a held relation's rows are exactly
   what its rules derive over `db` as it is. So `db` is not written while they are held — the
   write path refuses (`db/wrote!`)."
  [db syms]
  (reduce (fn [held sym]
            (let [n   (or (arity-of sym)
                          (throw (ex-info (str "cannot hold " sym " — no vocabulary relation of plain head vars by that name")
                                          {:relation sym})))
                  nm  (rname sym)
                  rel (str "held_" (subs nm 2))
                  vs  (mapv #(symbol (str "?h" %)) (range n))
                  {:keys [program]} (binding [*held* held]
                                      (db/clocked [:queries :compile-ms]
                                                  #(compiled (vec (concat [:find] vs [:where (apply list sym vs)])) db nil)))]
              (if (db/stats?)
                (let [t0 (System/nanoTime)]
                  (db/q db (str program "\n:replace " rel " {" (str/join ", " (map cvar vs)) "}"))
                  (let [ms   (Math/round (/ (- (System/nanoTime) t0) 1e6))
                        rows (ffirst (db/q db (str "?[count(h0)] := *" rel "[" (str/join ", " (map cvar vs)) "]")))]
                    (db/record! [:held] (fnil conj []) {:relation (str sym) :ms ms :rows rows})))
                (db/q db (str program "\n:replace " rel " {" (str/join ", " (map cvar vs)) "}")))
              (db/holding! db 1)
              (assoc held nm {:rel rel :arity n})))
          (or *held* {}) syms))

(defn ^{:malli/schema [:=> [:cat :CozoDb :map] :nil]}
  release!
  "Drop the stored relations `held` (`hold!`) put on `db`."
  [db held]
  (doseq [{:keys [rel]} (vals held)]
    (db/q db (str "::remove " rel))
    (db/holding! db -1))
  nil)

(defn ^{:malli/schema [:=> [:cat :CozoDb [:sequential :symbol] :any] :any]}
  with-held
  "Call `(f)` with the relations `syms` held on `db` (`hold!`), and release them after. `f`'s
   answer must be realized inside it: a lazy query that runs after the release derives again."
  [db syms f]
  (let [held (hold! db syms)]
    (try (binding [*held* held] (f))
         (finally (release! db (apply dissoc held (keys *held*)))))))

(defn ^{:malli/schema [:=> [:cat [:sequential :string] :any] [:vector :symbol]]}
  shared-relations
  "The vocabulary relations that two or more of `programs` (compiled CozoScript, `compile-body`'s
   lines) each define, and so each derive from nothing — as symbols `hold!` takes, in dependency
   order: a relation after every shared one it reaches through `index`'s `:refs`. Only relations
   a hold can store are named (`arity-of`), and only those a program cannot fold into its own
   join — a union, a recursion, a filtered generator, never a view.

   The materialization plan for a SET of programs run over one unchanging db: holding these first
   derives each once, where the programs alone derive each once apiece. Read off the programs
   themselves, so the plan is whatever they compile to — nobody keeps a list."
  [programs index]
  (let [holdable (into {} (map (fn [sym] [(rname sym) sym])) (keys (arities)))
        defined  (fn [p] (into #{} (comp (map second) (filter holdable))
                               (re-seq #"(?m)^([A-Za-z_][A-Za-z0-9_]*)\[" p)))
        ;; a VIEW (`inline-index`) is not planned: each program folds it into its own join, where
        ;; the compiler orients it against what that program binds and every probe is an index
        ;; seek. Held, it is a stored relation keyed on all its columns, probed from whichever end
        ;; a law binds — measured on nido, one law went from seconds to past its 120 s budget.
        views    (::inline index)
        shared   (into #{} (keep (fn [[n c]] (when (and (>= c 2) (not (contains? views n))) n)))
                       (frequencies (mapcat defined programs)))
        visit    (fn visit [[seen out] n]
                   (if (seen n)
                     [seen out]
                     (let [[seen out] (reduce visit [(conj seen n) out] (sort (:refs (index n))))]
                       [seen (cond-> out (shared n) (conj n))])))]
    (mapv holdable (second (reduce visit [#{} []] (sort shared))))))

;; ── entity: eid → attribute map (the d/entity replacement) ─────────────────────
(def ^:dynamic ^:private *reader*
  "The reader one operation over an unchanging db reads through (`with-reader`), or nil."
  nil)

(defn- reader-of
  "The reader bound for `db`, or nil — a reader serves the db it was opened on and no other."
  [db]
  (when (and *reader* (identical? db (:db *reader*))) *reader*))

(defn- ^:observational remember!
  "Keep `m` (`{eid attribute-map-or-nil}`) in reader `r`. ^:observational: what a reader keeps
   is exactly what reading again would answer, so keeping it changes nothing a caller computes."
  [r m]
  (vswap! (:entities r) into m)
  nil)

(defn- authored
  "A stored attribute as a reader names it: a slot by its short name, for an entity says itself what
   it is and so whose slots it holds."
  [a]
  (attribute/authored-name (keyword a)))

(defn- read-entity
  "`entity`'s read of one Int eid, every bucket at the key."
  [db eid]
  (let [rows (mapcat (fn [bucket]
                       (db/q db (str "?[a, v] := *" bucket "[" eid ", a, v]")))
                     ["t_int" "t_str" "t_bool"])
        m    (reduce (fn [acc [a v]] (assoc acc (authored a) v)) {} rows)]
    (when (seq m) (assoc m :db/id eid))))

(declare all-rels read-entities)

(defn ^{:malli/schema [:=> [:cat :CozoDb [:=> [:cat] :any]] :any]}
  with-reader
  "Call `(f)` with `db` read through one READER: every entity it reads (`entity`, `entities`) is
   read once, and every node's relations (`rels-from`) are read for the whole model in one go, the
   first time any are asked for. A renderer walking a model element by element asks a few queries
   per element otherwise — nido's whole design, rendered, was 482,643 queries.

   The scope is the operation, and nothing outlives it: `db` must not be written inside it, and
   whatever `f` answers must be realized inside it. A reader is for the db it was opened on — a
   query against any other reads it directly — and a nested call reads through the one open."
  [db f]
  (if (reader-of db)
    (f)
    (binding [*reader* {:db db :entities (volatile! {}) :rels (delay (all-rels db))}]
      (f))))

(defn ^{:malli/schema [:=> [:cat :CozoDb :any] :any]}
  entity
  "Resolve `eid` to its attribute map (the `d/entity` replacement): reads the typed buckets,
   so values come back in their real Int/String/Bool types (eid is a native handle), returning
   `{attr-keyword value}` (nil for an unknown eid). `eid` is a native Int handle OR an
   `[attr val]` lookup-ref (resolved to the matching eid first).

   The eid goes in the atom's KEY position — the same ⚠ INVARIANT the clause compiler observes,
   one level below the rules it was written about. `*t_str[e, a, v], e == <eid>` leaves the key
   free and filters, so it SCANS the bucket; `*t_str[<eid>, a, v]` seeks it. Measured on brian
   (12k structures): 22.7ms per call against 0.075ms — 300x, and this is the read every offender
   render makes four times over.

   A NON-INT eid throws rather than answering. Cozo has no way to tell a bare name in key
   position from a variable, so `*t_int[Clause, a, v]` does not error — it binds `Clause` and
   matches every row, which is silently the whole db instead of one entity. (Interpolating it
   unquoted did error, which is how a dangling type-reference used to abort a whole run.)"
  [db eid]
  (when-let [eid (if (lookup-ref? eid) (resolve-lookup db eid) eid)]
    (when-not (int? eid)
      (throw (ex-info (str "entity needs an Int eid (or a lookup-ref), got " (pr-str eid))
                      {:eid eid})))
    (if-let [r (reader-of db)]
      (let [known @(:entities r)]
        (if (contains? known eid)
          (get known eid)
          (let [m (read-entity db eid)]
            (remember! r {eid m})
            m)))
      (read-entity db eid))))

(defn ^{:malli/schema [:=> [:cat :CozoDb [:sequential :int]] [:map-of :int :map]]}
  entities
  "`{eid attribute-map}` for every Int eid of `eids` that names an entity — what `entity` answers
   for each, in three queries for all of them rather than three apiece. The eids go in as an input
   relation the buckets are joined to, so each is still a seek on the key, never a scan.

   A reader naming each node of a model it renders wants this: one `entity` a node is a query count
   that grows with the model, which is how a liveness reading of nido's own design came to ask
   thirty-one thousand."
  [db eids]
  (if-let [r (reader-of db)]
    (let [ids     (distinct eids)
          missing (remove #(contains? @(:entities r) %) ids)]
      (when (seq missing)
        (let [got (binding [*reader* nil] (entities db missing))]
          (remember! r (into {} (map (fn [e] [e (get got e)])) missing))))
      (let [known @(:entities r)]
        (into {} (keep (fn [e] (when-let [m (get known e)] [e m]))) ids)))
    (read-entities db eids)))

(defn- all-rels
  "Every reified relation of `db`, `{from-eid [{:r :kind :to :label :order :to-id}]}` — four
   queries over the whole model, for a reader (`with-reader`)."
  [db]
  (let [base   (q '[:find ?r ?f ?k ?to :where [?r :rel/from ?f] [?r :rel/kind ?k] [?r :rel/to ?to]] db)
        labels (into {} (q '[:find ?r ?l :where [?r :rel/from _] [?r :rel/label ?l]] db))
        orders (into {} (q '[:find ?r ?o :where [?r :rel/from _] [?r :rel/order ?o]] db))
        tids   (into {} (q '[:find ?to ?tid :where [?r :rel/to ?to] [?to :entity/id ?tid]] db))]
    (group-by :from (for [[r f k to] base]
                      {:r r :from f :kind k :to to :label (labels r) :order (orders r) :to-id (tids to)}))))

(defn ^{:malli/schema [:=> [:cat :CozoDb :int] [:sequential :map]]}
  rels-from
  "The reified relations from `eid`, each `{:r :kind :to :label :order :to-id}` — `:kind` as the
   store holds it (a string), `:label`, `:order` and the target's `:entity/id` nil where absent.
   Under a reader (`with-reader`) the whole model's are read once and this is a lookup; otherwise
   four queries for the one node."
  [db eid]
  (if-let [r (reader-of db)]
    (get @(:rels r) eid [])
    (let [base   (q '[:find ?r ?k ?to :in $ ?e :where [?r :rel/from ?e] [?r :rel/kind ?k] [?r :rel/to ?to]] db eid)
          labels (into {} (q '[:find ?r ?l :in $ ?e :where [?r :rel/from ?e] [?r :rel/label ?l]] db eid))
          orders (into {} (q '[:find ?r ?o :in $ ?e :where [?r :rel/from ?e] [?r :rel/order ?o]] db eid))
          tids   (into {} (q '[:find ?to ?tid :in $ ?e :where [?r :rel/from ?e] [?r :rel/to ?to] [?to :entity/id ?tid]] db eid))]
      (vec (for [[r k to] base]
             {:r r :from eid :kind k :to to :label (labels r) :order (orders r) :to-id (tids to)})))))

(defn- read-entities
  "`entities` read directly: three queries for all of `eids`."
  [db eids]
  (let [ids (vec (distinct eids))]
    (if (empty? ids)
      {}
      (let [rows (mapcat (fn [bucket]
                           (db/q db (str "ids[e] <- $ids\n?[e, a, v] := ids[e], *" bucket "[e, a, v]")
                                 {"ids" (mapv vector ids)}))
                         ["t_int" "t_str" "t_bool"])]
        (reduce (fn [acc [e a v]] (assoc-in acc [e (authored a)] v))
                (into {} (map (fn [e] [e {:db/id e}])) (distinct (map first rows)))
                rows)))))

;; `violation-names` (the worklist reader) lives in `fukan.cozo.law` alongside `check`/`violations-of`
;; — it reads check results, so it belongs with evaluation, not in the compiler.
