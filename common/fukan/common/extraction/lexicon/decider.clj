(ns fukan.common.extraction.lexicon.decider
  "The system a Lexicon domain is declared for, read as a DECIDER: which `defmethod` carries out
   the command an action `:enacts`.

   THE CONVENTION, and it is the domain's own data rather than anything configured: an action's
   `:enacts {:command c …}` says the action is carried out by the command map `{:command c …}`.
   Whatever takes that map and decides on it dispatches on its `:command`. So a command is
   REALIZED by a `defmethod` for `c` of any multimethod whose dispatch function reads `:command`
   off its last argument — written as the keyword itself (`(defmulti decide :command)`), as
   `(fn [_state command] (:command command))`, or as `#(:command %2)`. No multimethod is named; a
   project with two such multimethods realizes a command in either.

   Read from source, never loaded: the multimethods from the `defmulti` forms of the files under
   the paths (only a file whose text says `defmulti` is read), their methods from the Clojure
   extractor's own `Method` facts — so a realization is a reference to a node the code plane
   holds, and a method the extractor does not see realizes nothing.

   The same reading carries on into what a decide method EMITS and what a fold method WRITES
   (`fold-roots`), and links the domain's attributes to the key paths of the state they are placed
   at — a placement the domain declares with the caller property `:verdict/path` (`placed`), since
   nothing else says where an attribute lives in a system's state. An attribute declaring
   `:verdict/path false` has no place there: its adapter derives it (`AdapterDerived`). What is read is facts and a
   reading (`reading`), no law: the paths a fold writes are read from its body and the helpers of
   its file, and what it hands its state to beyond them is named, not followed."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [fukan.canvas.core.structure :as s :refer [defstructure]]
            [fukan.canvas.core.substrate :as sub]
            [fukan.common.extraction.clojure.method :as method :refer [Method]]
            [fukan.common.extraction.lexicon :as lx :refer [Attribute]]
            [fukan.common.extraction.source :as source]
            [fukan.cozo.query :as cq]))

(defn dispatch-key
  "The key the dispatch function `d` reads off its last argument, or nil: `K` for the keyword `K`,
   `(fn [… x] (K x))`, `(fn* [… x] (K x))` (what `#(K %2)` reads as)."
  [d]
  (cond
    (keyword? d) d
    (and (seq? d) ('#{fn fn*} (first d)))
    (let [[params & body] (if (symbol? (second d)) (nnext d) (next d))]
      (when (and (vector? params) (seq params) (= 1 (count body)))
        (let [b (first body)]
          (when (and (seq? b) (= 2 (count b)) (keyword? (first b)) (= (second b) (last params)))
            (first b)))))))

(defn- defmulti-dispatch
  "The dispatch function of the `(defmulti name doc? attr-map? dispatch-fn …)` form `f`."
  [f]
  (first (drop-while #(or (string? %) (map? %)) (nnext f))))

(defn multimethods
  "Every multimethod declared under `paths` that dispatches on a key: `{key #{\"ns/name\"}}`."
  [paths]
  (reduce (fn [m file]
            (reduce (fn [m form]
                      (if-let [k (when (and (seq? form) (= 'defmulti (first form)) (symbol? (second form)))
                                   (dispatch-key (defmulti-dispatch form)))]
                        (update m k (fnil conj #{}) (str (:ns file) "/" (name (second form))))
                        m))
                    m (:forms file)))
          {}
          (for [p paths
                f (source/source-files p)
                :when (str/includes? (slurp f) "defmulti")
                :let [file (source/read-file f)]
                :when file]
            file)))

(defn- method-parts
  "A `Method` id `\"ns/surface[dispatch]@impl-ns\"` as `[surface dispatch]`."
  [id]
  (let [open (str/index-of id "[") close (str/last-index-of id "]@")]
    (when (and open close (< open close))
      [(subs id 0 open) (subs id (inc open) close)])))

(defn methods-by
  "The `Method` ids among `code-roots`, as `{[surface dispatch] #{method-id}}` — the dispatch value
   spelled as clj-kondo spells it (`:lend`)."
  [code-roots]
  (reduce (fn [m [id iv]]
            (if-let [parts (when (= "Method" (name (:tag iv))) (method-parts id))]
              (update m parts (fnil conj #{}) id)
              m))
          {} code-roots))

(defn realizers
  "`(fn [command] #{method-id})`: the methods realizing a command — of a multimethod under `paths`
   dispatching on `:command`, for the command's value — among the `Method`s of `code-roots`."
  [paths code-roots]
  (let [surfaces (get (multimethods paths) :command)
        by       (methods-by code-roots)]
    (fn [c]
      (set (mapcat #(get by [% (pr-str c)]) surfaces)))))

;; ── change 4: what a decide method emits, what a fold method writes ──────────────────────────

(defn- head-name [form] (when (and (seq? form) (symbol? (first form))) (name (first form))))

(defn- method-forms
  "Every `(defmethod name dispatch …)` under `paths` of a multimethod in `surfaces`, as
   `{:surface :dispatch :file :params :body}` — `:params` the first arity's."
  [files surfaces]
  (for [file files
        form (:forms file)
        :when (and (seq? form) (= 'defmethod (first form)) (symbol? (second form)))
        :let [surface (str/join "/" (source/qualify file (second form)))]
        :when (surfaces surface)
        :let [[_ _ dv & tail] form
              tail   (if (symbol? (first tail)) (rest tail) tail)
              [params body] (if (vector? (first tail))
                              [(first tail) (rest tail)]
                              (let [a (first (filter seq? tail))] [(first a) (rest a)]))]]
    {:surface surface :dispatch dv :file file :params params :body body}))

(defn- helpers
  "The top-level functions `file` defines, by name: `{sym body}`."
  [file]
  (into {} (for [form (:forms file)
                 :when (and (seq? form) ('#{defn defn-} (first form)) (symbol? (second form)))]
             [(second form) (drop 2 form)])))

(defn- reach
  "`body` and the bodies of the functions of its own file it calls, transitively — what a method
   says through a helper is said by the method."
  [fns body]
  (loop [seen #{} todo [body] out []]
    (if-let [b (first todo)]
      (let [called (->> (tree-seq lx/inside lx/inside b)
                        (filter #(and (symbol? %) (contains? fns %) (not (seen %)))) distinct)]
        (recur (into seen called) (into (vec (rest todo)) (map fns called)) (conj out b)))
      out)))

(defn emitted
  "The events `body` (with what it reaches) writes down: every keyword value under one of the
   `event-keys` in a map literal, as `#{[key value]}`."
  [event-keys bodies]
  (set (for [b bodies
             m (tree-seq lx/inside lx/inside b)
             :when (map? m)
             [k v] m
             :when (and (event-keys k) (keyword? v))]
         [k v])))

;; What a fold method writes: the key paths of the state it is handed, read off `assoc`, `assoc-in`,
;; `update`, `update-in`, `dissoc` and `merge` applied to it — directly, threaded through `->` and
;; `cond->`, through a `let` naming the state or a part of it, into the function an `update` applies
;; (`#(…)`, `(fn [x] …)`, or one of the writers itself) and into a map literal written at a path. A
;; key that is not a literal is `*`. Anything else the state is handed to — a helper, a recursive
;; fold, `reduce`, `into` — is not followed: the method is marked as read in part, with what.

(def ^:private writers #{"assoc" "assoc-in" "update" "update-in" "dissoc" "merge"})
(def ^:private readers
  #{"get" "get-in" "contains?" "keys" "vals" "select-keys" "find" "count" "seq" "empty?" "some?"
    "nil?" "=" "not=" "some->" "some->>" "when-some" "if-some" "str" "pr-str" "println" "boolean"
    "identity" "first" "second" "last" "if" "if-not" "when" "when-not" "cond" "case" "condp" "do" "and" "or" "not"})

(defn- key-of [k] (if (keyword? k) k '*))

(defn- thread-first [x forms]
  (reduce (fn [acc f] (if (seq? f) (apply list (first f) acc (rest f)) (list f acc))) x forms))

(defn- fn-arity
  "The params and body of the single-arity `(defn name doc? attr-map? [params] body…)` tail
   `tail` (what `helpers` keeps), or nil."
  [tail]
  (let [tail (drop-while #(or (string? %) (map? %)) tail)]
    (when (vector? (first tail)) [(first tail) (rest tail)])))

(defn- writes-of
  "`{:writes #{path} :unread #{what}}` of a fold body, the state handed in as `state`. A function
   of the method's own file the state (or a part of it) is handed to is read too, its parameter
   standing for what it was handed."
  [fns state body]
  (let [writes (volatile! #{}) unread (volatile! #{}) entered (volatile! #{})
        write! (fn [p] (vswap! writes conj p))]
    (letfn [(base [env x]
              (cond
                (symbol? x) (env x)
                (seq? x) (let [h (head-name x)]
                           (cond
                             (writers h) (base env (second x))
                             (= "->" h) (base env (thread-first (second x) (nnext x)))
                             (= "cond->" h) (base env (second x))
                             :else nil))))
            ;; a value put at `p`: a map literal sets the keys it has, anything else the whole of `p`
            (put [env p v]
              (if (map? v)
                (doseq [[k vv] v] (put env (conj p (key-of k)) vv))
                (do (write! p) (walk env v))))
            ;; the value at `p` updated by `f`: a writer or a function read writes what they write
            ;; below `p`; any other function sets the whole of `p`
            (apply-fn [env p f args]
              (let [[params & fbody] (when (and (seq? f) ('#{fn fn*} (first f)))
                                       (if (symbol? (second f)) (nnext f) (next f)))]
                (cond
                  (and (symbol? f) (writers (name f)))
                  (walk (assoc env '__part p) (apply list f '__part args))
                  (and (vector? params) (symbol? (first params)))
                  (run! #(walk (assoc env (first params) p) %) fbody)
                  :else (do (write! p) (walk env f))))
              (run! #(walk env %) args))
            (walk [env x]
              (let [h (head-name x)]
                (cond
                  (not (seq? x)) (when (coll? x) (run! #(walk env %) (lx/inside x)))
                  (= "->" h) (walk env (thread-first (second x) (nnext x)))
                  (= "cond->" h) (let [[_ v & clauses] x]
                                   (walk env v)
                                   (doseq [[t f] (partition 2 clauses)]
                                     (walk env t) (walk env (thread-first v [f]))))
                  ('#{"let" "let*" "loop" "when-let" "if-let" "when-some" "if-some"} h)
                  (let [[_ bindings & more] x
                        env' (reduce (fn [e [b init]]
                                       (walk e init)
                                       (if-let [p (and (symbol? b) (base e init))] (assoc e b p) e))
                                     env (partition 2 bindings))]
                    (run! #(walk env' %) more))
                  (writers h)
                  (let [[_ target & args] x
                        p (base env target)]
                    (walk env target)
                    (if-not p
                      (run! #(walk env %) args)
                      (case h
                        "assoc"     (doseq [[k v] (partition 2 args)] (put env (conj p (key-of k)) v))
                        "assoc-in"  (let [[ks v] args
                                          q (if (vector? ks) (into p (map key-of ks)) (conj p '*))]
                                      (put env q v))
                        "dissoc"    (doseq [k args] (write! (conj p (key-of k))))
                        "merge"     (doseq [m args]
                                      (if (map? m) (put env p m) (do (write! (conj p '*)) (walk env m))))
                        "update"    (let [[k f & more] args] (apply-fn env (conj p (key-of k)) f more))
                        "update-in" (let [[ks f & more] args
                                          q (if (vector? ks) (into p (map key-of ks)) (conj p '*))]
                                      (apply-fn env q f more)))))
                  :else
                  (let [handed (keep-indexed (fn [i a] (when-let [p (base env a)] [i p])) (rest x))
                        [params fbody] (when (symbol? (first x)) (some-> (fns (first x)) fn-arity))]
                    (cond
                      (or (empty? handed) (keyword? (first x)) (readers h)) nil
                      ;; a helper of the file: read once, its parameters standing for what it was
                      ;; handed (a second call reads nothing new about which keys it writes)
                      (and params (not-any? #{'&} params) (every? #(symbol? (get params (first %))) handed))
                      (when-not (@entered (first x))
                        (vswap! entered conj (first x))
                        (let [env' (into {} (map (fn [[i p]] [(params i) p])) handed)]
                          (run! #(walk env' %) fbody)))
                      :else (vswap! unread conj (if h h (pr-str (first x)))))
                    (run! #(walk env %) (lx/inside x))))))]
      (run! #(walk {state []} %) body))
    {:writes @writes :unread @unread}))

;; ── the facts ────────────────────────────────────────────────────────────────────────────────

(defstructure Event
  "An event the system's decider writes down and folds: the keyword value under the dispatch key of
   a fold multimethod (`:event`). `:emitted-by` the decide methods whose body — or a function of
   their own file it calls — writes it in a map literal; `:applied-by` the fold methods for it."
  {:emitted-by [:* Method]
   :applied-by [:* Method]})

(defstructure StatePath
  "A key path into the state a fold multimethod folds (`[:copies * :status]`, `*` for a key that is
   not a literal), named by the path. `:path-parent` the path one key shorter; `:holds-attribute`
   the attributes the domain places there (`:verdict/path`)."
  {:path-parent     [:? StatePath]
   :holds-attribute [:* Attribute]})

(defstructure AdapterDerived
  "An attribute the domain says has no place in the system's state (`:verdict/path false`): the
   adapter projecting the state derives it. Neither placed nor unwritten, and never enclosed."
  {:derived-attribute Attribute})

(defstructure Fold
  "What one fold method was read to write: `:fold-of` the method, `:fold-writes` the key paths of
   its state it writes. `:unread` names what the state was handed to that the reading does not
   follow (a function of another namespace, a recursive fold, `reduce`): when it is there, the
   paths are what the method writes at least, not all it writes."
  {:fold-of     Method
   :fold-writes [:* StatePath]
   :unread      [:? :string]})

;; ── reading them ─────────────────────────────────────────────────────────────────────────────

(defn- files-saying
  "The readable source files under `paths` whose text says `text`."
  [paths text]
  (for [p paths
        f (source/source-files p)
        :when (str/includes? (slurp f) text)
        :let [file (source/read-file f)]
        :when file]
    file))

(defn- star [p] (mapv #(if (= :* %) '* %) p))

(defn- id-path
  "Where an entity placed at `ep` holds its id: the key its last `:*` stands for, `ep` up to that
   segment (`[:units :*]` for `[:units :* :session]`). Nil for a path with no `:*`."
  [ep]
  (when-let [i (some #(when (= :* (nth ep %)) %) (reverse (range (count ep))))]
    (subvec ep 0 (inc i))))

(defn placed
  "Where the domain places each stored attribute in the state, from the caller property
   `:verdict/path`: an entity's (`[:map {:verdict/path [:copies :*]} …]`, `:*` standing for its
   id) followed by the attribute's own (`{:verdict/path [:lent-to]}`), which defaults to the
   attribute's name (`[:status]` for `:copy/status`). The entity's id is the key its path's `:*`
   matches, so it is placed at that segment (`[:copies :*]`), whatever it declares. `{attribute
   path}`; an attribute of an entity placing none is not placed, nor one declaring `:verdict/path
   false` (`adapter-derived`), one that is derived or only a reverse, nor the id of an entity whose
   path has no `:*`."
  [{:keys [facts shape-props]}]
  (into {} (for [[shape fs] facts
                 :let [ep (:verdict/path (get shape-props shape))]
                 :when (vector? ep)
                 {:keys [key kind props]} fs
                 :when (#{"stored" "ref" "refs"} kind)
                 :let [rel (:verdict/path props)]
                 :when (not (false? rel))
                 :let [p (if (= "id" (name key))
                           (id-path ep)
                           (into ep (if (vector? rel) rel [(keyword (name key))])))]
                 :when p]
             [key (star p)])))

(defn adapter-derived
  "The attributes the domain says have no place in the state — `:verdict/path false` — of the
   entities it places: what their adapter derives."
  [{:keys [facts shape-props]}]
  (sort (for [[shape fs] facts
              :when (vector? (:verdict/path (get shape-props shape)))
              {:keys [key props]} fs
              :when (false? (:verdict/path props))]
          key)))

(defn- path-id [surface p] (str "path:" surface " " (pr-str p)))

(defn fold-roots
  "The roots of the system's decider under `paths`: the `Event`s its decide methods emit and its
   fold methods apply, what each fold method writes (`Fold`), and the `StatePath`s written or
   placed, and the attributes the adapter derives (`AdapterDerived`). A decide multimethod dispatches on `:command`; a FOLD multimethod is any other
   multimethod dispatching on a key, and an event is the keyword under that key in a map literal a
   decide method writes. Only methods the Clojure extractor holds (`code-roots`) are named.
   Nothing when the project has no decide multimethod."
  [paths code-roots decls]
  (let [mm       (multimethods paths)
        commands (get mm :command)
        keyed    (dissoc mm :command)]
    (when (and (seq commands) (seq keyed))
      (let [code-ids   (set (map first code-roots))
            files      (vec (files-saying paths "defmethod"))
            fns-of     (memoize helpers)
            with-id    (fn [ms] (keep (fn [{:keys [surface dispatch file] :as m}]
                                        (let [id (method/method-id surface (pr-str dispatch) (str (:ns file)))]
                                          (when (code-ids id) (assoc m :id id))))
                                      ms))
            surface-of (into {} (for [[k ss] keyed, s ss] [s k]))
            decides    (with-id (method-forms files commands))
            folds      (with-id (method-forms files (set (keys surface-of))))
            event-id   (fn [[k v]] (str "event:" k " " (pr-str v)))
            emits      (for [m decides
                             ev (emitted (set (keys keyed)) (reach (fns-of (:file m)) (:body m)))]
                         [ev :emitted-by (:id m)])
            applies    (for [m folds :when (keyword? (:dispatch m))]
                         [[(surface-of (:surface m)) (:dispatch m)] :applied-by (:id m)])
            read       (for [m folds
                             :let [state (first (:params m))]]
                         (assoc m :read (if (symbol? state)
                                          (writes-of (fns-of (:file m)) state (:body m))
                                          {:writes #{} :unread #{"its state destructured"}})))
            at         (placed decls)
            paths-of   (fn [s] (into (set (mapcat (comp :writes :read) (filter #(= s (:surface %)) read)))
                                     (vals at)))
            all-paths  (set (for [s (set (map :surface folds))
                                  p (paths-of s)
                                  n (range 1 (inc (count p)))]
                              [s (subvec p 0 n)]))
            holders    (group-by val at)]
        (concat
         (for [[ev rows] (group-by first (concat emits applies))]
           [(event-id ev)
            (sub/->InstanceValue ::Event (pr-str (second ev)) nil nil
                                 (vec (for [[rk rs] (group-by second rows)]
                                        {:rk rk :card :many :targets (mapv sub/->Ref (sort (distinct (map last rs))))}))
                                 false)])
         (for [[s p] all-paths]
           [(path-id s p)
            (sub/->InstanceValue ::StatePath (pr-str p) nil nil
                                 (cond-> []
                                   (next p) (conj {:rk :path-parent :card :optional
                                                   :targets [(sub/->Ref (path-id s (pop p)))]})
                                   (holders p) (conj {:rk :holds-attribute :card :many
                                                      :targets (mapv (comp sub/->Ref lx/attribute-id key)
                                                                     (sort-by str (holders p)))}))
                                 false)])
         (for [a (adapter-derived decls)]
           [(str "adapter-derived:" (lx/attribute-id a))
            (sub/->InstanceValue ::AdapterDerived (str (namespace a) "/" (name a)) nil nil
                                 [{:rk :derived-attribute :card :one :targets [(sub/->Ref (lx/attribute-id a))]}]
                                 false)])
         (for [{:keys [id surface dispatch read]} read]
           [(str "fold:" id)
            (sub/->InstanceValue ::Fold (pr-str dispatch) nil
                                 {:val/unread (when (seq (:unread read)) (str/join ", " (sort (:unread read))))}
                                 (cond-> [{:rk :fold-of :card :one :targets [(sub/->Ref id)]}]
                                   (seq (:writes read))
                                   (conj {:rk :fold-writes :card :many
                                          :targets (mapv #(sub/->Ref (path-id surface %)) (sort-by pr-str (:writes read)))}))
                                 false)]))))))

;; ── the reading ──────────────────────────────────────────────────────────────────────────────

(defn- meets?
  "Whether the written path `w` and the placed path `p` agree on the keys they share: a written `*`
   standing for any key, a placed `*` met only by a written one."
  [w p]
  (every? true? (map (fn [wk pk] (or (= wk pk) (and (= '* wk) (not= '* pk)))) w p)))

(defn- covers?
  "Whether a write of `w` writes (part of) the value at the placed path `p`: `w` is `p` or below it."
  [w p]
  (and (>= (count w) (count p)) (meets? w p)))

(defn- encloses?
  "Whether a write of `w` sets the value holding the placed path `p` whole: `w` is above `p`."
  [w p]
  (and (< (count w) (count p)) (meets? w p)))

(defn reading
  "How far the domain's declarations meet the system's decider, in the model `db`:

     :commands    what declarations enact, realized or not: `{:enacted n :realized n
                  :unrealized [[declaration command]]}`
     :events      `{:total n :emitted n :applied n :unapplied [event] :unemitted [event]}` — an
                  event emitted that no fold applies, one folded that no decide method was read to
                  emit (it may be emitted elsewhere, or through what the reading does not follow)
     :folds       `{:total n :read-whole n :read-in-part [[method what]]}`
     :attributes  `{:placed n :written n :enclosed [[attribute path]] :unwritten [[attribute
                  path]] :derived [attribute]}` — `:derived` the attributes their adapter derives
                  (`:verdict/path false`), which are not placed; a placed attribute is WRITTEN when a fold writes its path or below it,
                  ENCLOSED when no fold does but one writes the value holding it whole (a map put
                  at its parent's path, its own key unread), read only from the folds' own bodies
                  and the helpers of their file

   A reading, not a law: what a fold hands its state to is not followed, so a placed attribute no
   fold is read to write may still be written."
  [db]
  (let [rules (s/vocab-rules)
        q     (fn [query & args] (apply cq/q query db rules args))
        ;; both an action and a consequence enact; each is asked for as itself, its slot being its own
        enacting (fn [query] (into #{} (mapcat #(q query %)) [:fukan.common.extraction.lexicon.domain/Action
                                                              :fukan.common.extraction.lexicon.domain/Consequence]))
        enacted  (enacting '[:find ?n ?c :in $ % ?s :where [?a :structure/of ?s] [?a :val/enacts ?c] [?a :entity/name ?n]])
        realized (set (map first (enacting '[:find ?n :in $ % ?s :where [?a :structure/of ?s] [?a :val/enacts _] (realized-by ?a _) [?a :entity/name ?n]])))
        events   (set (map first (q '[:find ?n :in $ % :where (is ?e ::Event) [?e :entity/name ?n]])))
        emitted  (set (map first (q '[:find ?n :in $ % :where (is ?e ::Event) (emitted-by ?e _) [?e :entity/name ?n]])))
        applied  (set (map first (q '[:find ?n :in $ % :where (is ?e ::Event) (applied-by ?e _) [?e :entity/name ?n]])))
        folds    (q '[:find ?m :in $ % :where (is ?f ::Fold) (fold-of ?f ?x) [?x :entity/id ?m]])
        partial  (q '[:find ?m ?u :in $ % :where (is ?f ::Fold) [?f :val/unread ?u] (fold-of ?f ?x) [?x :entity/id ?m]])
        writes   (set (map (comp edn/read-string first)
                           (q '[:find ?n :in $ % :where (is ?f ::Fold) (fold-writes ?f ?p) [?p :entity/name ?n]])))
        placed   (q '[:find ?an ?pn :in $ % :where (is ?p ::StatePath) (holds-attribute ?p ?a)
                                                   [?a :entity/name ?an] [?p :entity/name ?pn]])
        missed   (sort (for [[a pn] placed :let [p (edn/read-string pn)] :when (not-any? #(covers? % p) writes)] [a pn]))
        ;; written only as part of the value enclosing it: its container is written whole
        enclosed (filter (fn [[_ pn]] (let [p (edn/read-string pn)]
                                        (some #(encloses? % p) writes)))
                         missed)
        unwritten (remove (set enclosed) missed)
        derived  (sort (map first (q '[:find ?an :in $ % :where (is ?d ::AdapterDerived) (derived-attribute ?d ?a)
                                                         [?a :entity/name ?an]])))]
    {:commands   {:enacted (count enacted) :realized (count realized)
                  :unrealized (vec (sort (remove (comp realized first) enacted)))}
     :events     {:total (count events) :emitted (count emitted) :applied (count applied)
                  :unapplied (vec (sort (remove applied emitted)))
                  :unemitted (vec (sort (remove emitted applied)))}
     :folds      {:total (count folds) :read-whole (- (count folds) (count partial))
                  :read-in-part (vec (sort partial))}
     :attributes {:placed (count placed) :written (- (count placed) (count missed))
                  :enclosed (vec enclosed) :unwritten (vec unwritten) :derived (vec derived)}}))
