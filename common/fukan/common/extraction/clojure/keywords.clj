(ns fukan.common.extraction.clojure.keywords
  "What code does with a keyword it writes down, read from its forms: takes something out of an
   argument under one, hands one to a function, or writes one beside a function in a map.

   clj-kondo reports where a keyword stands, and not what it is there for; the form around it says
   that. The reading is of single forms, so it needs nothing of the project but which name is whose
   (`:id-at`) and which namespace an alias is.")

(defn- spelled
  "`k` as the project knows it: `name`, or `namespace/name`. An auto-resolved one was read under a
   made-up namespace (`resolve-ns` gives the real one, and nil where the file has no such alias)."
  [resolve-ns k]
  (if-let [n (namespace k)]
    (when-let [n (resolve-ns n)] (str n "/" (name k)))
    (name k)))

(defn- destructured
  "The keys the binding form `pattern` takes out of what it is bound to, at any depth."
  [pattern]
  (cond
    (map? pattern)
    (mapcat (fn [[k v]]
              (cond
                (and (keyword? k) (#{"keys" "syms"} (name k)) (vector? v))
                (when (= "keys" (name k))
                  (for [s v :when (ident? s)]
                    (keyword (or (namespace s) (namespace k)) (name s))))
                (keyword? k) nil
                :else (concat (when (keyword? v) [v]) (destructured k))))
            pattern)
    (vector? pattern) (mapcat destructured pattern)))

(defn- whole
  "The names `pattern` gives to all of what it is bound to."
  [pattern]
  (cond
    (symbol? pattern) [pattern]
    (coll? pattern) (let [as (if (map? pattern) (:as pattern) (second (drop-while #(not= :as %) pattern)))]
                      (when (symbol? as) [as]))))

(def ^:private writes-functions
  "The heads, by name, of the forms that write a function's parameters."
  #{"defn" "defn-" "defmethod" "fn" "fn*"})

(defn- parameter-vectors [form]
  (when (and (seq? form) (symbol? (first form)) (writes-functions (name (first form))))
    ;; a method's dispatch value may be a vector of its own
    (let [parts (cond-> (rest form) (= "defmethod" (name (first form))) (->> (drop 2)))]
      (if-let [params (first (filter vector? parts))]
        [params]
        (keep #(when (and (seq? %) (vector? (first %))) (first %)) parts)))))

(defn- looked-up
  "The keys `form` itself takes out of one of the `arguments`, by looking them up or by binding what
   is in it."
  [arguments form]
  (when (and (seq? form) (seq form))
    (let [[head a b] form
          op (when (symbol? head) (name head))]
      (cond
        (keyword? head) (when (arguments a) [head])
        (= "get" op) (when (and (arguments a) (keyword? b)) [b])
        (= "get-in" op) (when (and (arguments a) (vector? b)) (take-while keyword? b))
        (#{"->" "some->"} op) (when (arguments a)
                                (take-while keyword? (map #(if (and (seq? %) (= 1 (count %))) (first %) %) (drop 2 form))))
        (and (#{"let" "when-let" "if-let" "when-some" "if-some" "loop"} op) (vector? a))
        (mapcat (fn [[pattern value]] (when (arguments value) (destructured pattern))) (partition 2 a))))))

(defn- beside
  "`[[key keyword]…]`: the keywords the map `m` writes under its keys other than `under`, alone or in a
   vector or a set. Of a map that has the key `under` itself it is what stands there: two maps keyed
   alike speak of the same thing."
  [m under]
  (for [[k v] (sort-by (comp str key) (dissoc m under))
        :when (keyword? k)
        :let [v (if (map? v) (get v under) v)]
        said (cond (keyword? v) [v]
                   (and (set? v) (every? keyword? v)) (sort v)
                   (and (vector? v) (every? keyword? v)) v)]
    [k said]))

(defn readings
  "What the `forms` of one file do with keywords, each with the position `:at` which it does so:

     {:draws key}                          a function takes what is under `key` out of an argument
     {:passes key :to id}                  a call hands the project's function `id` the keyword
     {:under key :keyed id :beside [[k key]…]}
                                           a map has the project's `id` under `key`, and keywords beside it

   `id-at` answers the id of the function or definition named at a `[line column]`, and nil for any
   other name; `function?` tells which ids are functions; `resolve-ns` is as in `spelled`."
  [forms {:keys [id-at function? resolve-ns]}]
  (let [spell (partial spelled resolve-ns)
        id    (fn [form]
                (let [form (if (and (seq? form) (= 'var (first form))) (second form) form)]
                  (when-let [{:keys [line column]} (and (symbol? form) (meta form))]
                    (id-at [line column]))))]
    (letfn [(walk [form at arguments]
              (let [at     (let [{:keys [line column]} (when (coll? form) (meta form))] (if line [line column] at))
                    params (parameter-vectors form)
                    names  (into arguments (mapcat #(mapcat whole %)) params)
                    draws  (concat (mapcat #(mapcat destructured %) params) (looked-up arguments form))
                    callee (when (seq? form) (id (first form)))]
                (concat
                 (for [k (keep spell draws)] {:at at :draws k})
                 (when (and callee (function? callee))
                   (for [k (keep spell (filter keyword? (rest form)))] {:at at :passes k :to callee}))
                 (when (and (map? form) (not (record? form)))
                   (for [[under v] form
                         :when (keyword? under)
                         :let [held (id v)
                               said (when held (for [[k v] (beside form under) :let [k (spell k) v (spell v)] :when (and k v)] [k v]))]
                         :when (seq said)]
                     {:at at :under (spell under) :keyed held :beside said}))
                 (mapcat #(walk % at names)
                         (cond (reader-conditional? form) [(:form form)]
                               (tagged-literal? form)     [(:form form)]
                               (map? form)                (mapcat identity form)
                               (coll? form)               form)))))]
      (into [] (mapcat #(walk % nil #{})) forms))))
