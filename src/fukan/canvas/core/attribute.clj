(ns fukan.canvas.core.attribute
  "ATTRIBUTE SCOPE (doc/STACK.md §10): a slot is written short and means the attribute of the
   structure that declares it.

   An author writes `:val/at` in a law and `{:at …}` in an instance; what the store holds is
   `:fukan.fabric.ledger.Evidence/at` — the slot under the structure whose declaration wrote it, an
   inherited slot under its genus. So two structures may each declare a slot of one name and mean
   two things, and neither can be read as the other.

   `stored-name` is the ONE place that name is made, `authored-name` its inverse. A node keeps the
   short names until it is written, and its digest and content key are taken over those, so what an
   attribute is stored as is no part of what a node says. The three who need the stored name ask
   here: the build as it writes a node (`stored-node`), the kernel as it lowers a declaration, and
   the query compiler as it reads a query (`resolve-clauses`).

   A short name in a clause is resolved by what the clause's own body SAYS the variable is, never by
   the name being unique among the structures loaded: a structure declared later would then change
   what a law already written means. One variable may go unsaid, a declaration's own SUBJECT: the
   first offender of a law that is not `:global`, and the `?e` of an `:eq` membership body. A slot
   read of any other variable nothing is said of is refused, also where the declaring structure has
   a slot of that name: taking it for that one would read another sort's as empty.

   Every function takes `sdef-of`, a tag → its structure declaration, so nothing here holds a
   registry."
  (:require [clojure.string :as str]
            [fukan.canvas.core.substrate :as sub]))

(defn ^{:malli/schema [:=> [:cat :keyword] :boolean]}
  kernel-attr?
  "Whether `attr` is what the kernel itself stamps on a node, under `:val/` and declared by no
   structure: it is nobody's slot, so it keeps the one name everywhere. No slot may take the name."
  [attr]
  (contains? #{sub/stratum-attr sub/plane-attr} attr))

(defn- short-name?
  "Whether `attr` is a slot's short name, `:val/<slot>`."
  [attr]
  (and (keyword? attr) (= "val" (namespace attr))))

(defn- declarer
  "The tag that declares slot `slot` (a scalar slot, or the companion form of one) of the sort `tag`:
   `tag` itself, or the genus it inherits the slot from. nil where neither does. A structure may not
   restate a slot of its genus, so there is never a second."
  [sdef-of tag slot]
  (loop [t tag, seen #{}]
    (when-let [sd (and t (not (seen t)) (sdef-of t))]
      (if (some (fn [{:keys [rel payload type-form?]}] (and type-form? (or (= slot rel) (= slot payload))))
                (or (:authored-slots sd) (:slots sd)))
        t
        (recur (:sub sd) (conj seen t))))))

(defn ^{:malli/schema [:=> [:cat :any :keyword :keyword] [:maybe :keyword]]}
  stored-name
  "What a node of the sort `tag` stores the short name `attr` under: `:val/at` of an Evidence →
   `:fukan.fabric.ledger.Evidence/at`. nil where no structure it is one of declares such a slot."
  [sdef-of tag attr]
  (when-let [t (declarer sdef-of tag (keyword (name attr)))]
    (keyword (str (namespace t) "." (name t)) (name attr))))

(defn ^{:malli/schema [:=> [:cat :keyword] :keyword]}
  authored-name
  "The inverse of `stored-name`: the short name of a stored attribute, and any other attribute as it
   is. A structure's tag has a namespace, so a slot's always holds a dot and the kernel's own
   (`:entity/id`, `:rel/from`) never does."
  [attr]
  (if (str/includes? (str (namespace attr)) ".") (keyword "val" (name attr)) attr))

(defn ^{:malli/schema [:=> [:cat :any :map] :map]}
  stored-node
  "`node`, an attribute map as the assembler emits it, with each short name as its sort stores it.
   A name its sort does not declare is left as it is: the kernel's stamps, and anything else, which
   the store then refuses (`stored-attr`)."
  [sdef-of node]
  (let [tag (:structure/of node)]
    (reduce-kv (fn [m a v] (assoc m (or (when (and tag (short-name? a)) (stored-name sdef-of tag a)) a) v))
               {} node)))

(defn ^{:malli/schema [:=> [:cat :keyword] :keyword]}
  stored-attr
  "`attr`, as a datom about to be written names it. Refused where it is a slot's short name: no clause
   reads a slot by one, so the datom would be stored and never met, and a law over it would pass for
   want of anything to look at."
  [attr]
  (if (and (short-name? attr) (not (kernel-attr? attr)))
    (throw (ex-info (str attr " is a slot's short name, and a node stores a slot under the structure that "
                         "declares it: write the node through `stored-node`, or the attribute in full, "
                         ":<the structure's namespace>.<Sort>/" (name attr) ".")
                    {:refused :attribute-unsaid :attribute attr}))
    attr))

;; ── a clause's short names ───────────────────────────────────────────────────

(defn- said
  "What the clauses of one body say a variable is — `(is ?x Sort)` or `[?x :structure/of tag]` — as
   `{?x #{tag}}`. Only the body's own: what an alternative or a negation inside it says holds in
   there alone."
  [clauses]
  (reduce (fn [m c]
            (let [[v tag] (cond (and (seq? c) (= 'is (first c)))               [(nth c 1 nil) (nth c 2 nil)]
                                (and (vector? c) (= :structure/of (nth c 1 nil))) [(nth c 0) (nth c 2 nil)])]
              (cond-> m (keyword? tag) (update v (fnil conj #{}) tag))))
          {} clauses))

(defn- refuse
  [clause v attr stated candidates]
  (let [slot (name attr)]
    (throw (ex-info
            (str (pr-str clause) " does not say whose :" slot " it reads: "
                 (cond
                   (seq candidates) (str v " is said to be " (str/join " and " (sort (map str stated)))
                                         ", which declare it apart")
                   (seq stated)     (str v " is said to be " (str/join " and " (sort (map str stated)))
                                         ", which declares no such slot")
                   :else            (str "nothing in the same body says what " v " is"))
                 ". A slot belongs to the structure that declares it, so say which one beside the "
                 "clause — (is " v " Sort) — or write the attribute in full, "
                 ":<the structure's namespace>.<Sort>/" slot ".")
            {:refused :attribute-unsaid :clause clause :attribute attr :said (vec stated)}))))

(defn- resolve-attr
  "The stored name of the short name `attr` that `clause` reads of `v`: the kernel's own stamp as it
   is; else the slot of what `v` is said to be. Anything else is refused — except where `v` is said
   to be a sort nobody has registered yet (a forward reference), which is left for the lowering,
   where every sort is."
  [sdef-of said clause v attr]
  (let [stated     (get said v)
        candidates (into #{} (keep #(stored-name sdef-of % attr)) stated)]
    (cond
      (kernel-attr? attr)                attr
      (= 1 (count candidates))           (first candidates)
      (seq candidates)                   (refuse clause v attr stated candidates)
      (some #(nil? (sdef-of %)) stated)  attr
      :else                              (refuse clause v attr stated nil))))

(defn ^{:malli/schema [:=> [:cat [:=> [:cat :keyword] :any] :any [:? :map]] :any]}
  resolve-clauses
  "`clauses`, one body, with every short name in it as the store holds it. `outer` is what is known
   of the body's variables before it says anything, as `{?x #{tag}}`: what the body around it says,
   or the declaration's own subject. A negation and a measure read their surroundings' variables; the
   helper of a `not-join` or an `or-join` only those it is joined on. Resolving twice changes
   nothing."
  ([sdef-of clauses] (resolve-clauses sdef-of clauses {}))
  ([sdef-of clauses outer]
   (let [said (merge-with into outer (said clauses))
         in   (fn [cs] (resolve-clauses sdef-of cs said))
         on   (fn [vars cs] (resolve-clauses sdef-of cs (select-keys said vars)))
         keep-meta (fn [c c*] (cond-> c* (meta c) (with-meta (meta c))))]
     (mapv (fn [c]
             (cond
               (and (vector? c) (<= 2 (count c)) (short-name? (nth c 1)))
               (assoc c 1 (resolve-attr sdef-of said c (nth c 0) (nth c 1)))

               (and (seq? c) (symbol? (first c)))
               (keep-meta c
                 (case (first c)
                   not      (apply list 'not (in (rest c)))
                   not-join (apply list 'not-join (second c) (on (second c) (drop 2 c)))
                   or-join  (apply list 'or-join (second c)
                                   (for [d (drop 2 c)]
                                     (if (and (seq? d) (= 'and (first d)))
                                       (keep-meta d (apply list 'and (on (second c) (rest d))))
                                       (first (on (second c) [d])))))
                   measure  (apply list 'measure (nth c 1) (nth c 2) (in (drop 3 c)))
                   c))

               :else c))
           clauses))))

(defn ^{:malli/schema [:=> [:cat [:=> [:cat :keyword] :any] :any] :any]}
  resolve-rule
  "A rule `[head clause…]` with its body's short names resolved. A head says nothing of what its
   variables are, so the body says it of each one whose slot it reads."
  [sdef-of [head & body]]
  (into [head] (resolve-clauses sdef-of body)))

(defn ^{:malli/schema [:=> [:cat :any :map] :map]}
  resolve-law
  "`law` with the short names of its `:where` and its `:rules` resolved. A law that is not `:global`
   is about its scope's instances (its owner's, unless it says), so its first offender is said to be
   one. That is the only variable a law may leave unsaid, and its `:where` the only body: a rule's
   head may be called with anything."
  [sdef-of {:keys [scope owner offenders where rules] :as law}]
  (let [about (case scope :global nil, nil owner, scope)]
    (cond-> (assoc law :where (resolve-clauses sdef-of where (if about {(first offenders) #{about}} {})))
      rules (assoc :rules (mapv #(resolve-rule sdef-of %) rules)))))
