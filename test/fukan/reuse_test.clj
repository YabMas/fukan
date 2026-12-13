(ns fukan.reuse-test
  "Reuse lives in the four sanctioned scopes and nowhere else (G1 of the performance reference
   architecture). A value kept beyond the call that derived it is either a cache declared with
   `fukan.cozo.db/cache!` — scope, key, bound, owner — or state that derives nothing (a registry,
   a plug-point, a handle), marked `:fukan/state` with the reason. A top-level `atom`, `memoize`,
   `volatile!` or mutable Java map that is neither is how two caches come to disagree about one
   fact, which is what this refuses.

   Function-local memos (a `memoize` inside a `let`) die with the call — the operation scope — and
   are not top-level, so they pass."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]))

(def ^:private roots ["src" "common" "fabric"])

(def ^:private stateful
  "What a top-level def's init may not reach for undeclared."
  #{'atom 'memoize 'volatile! 'ref 'agent
    'java.util.HashMap. 'java.util.WeakHashMap. 'java.util.concurrent.ConcurrentHashMap.
    'java.util.Collections/synchronizedMap})

(defn- forms [f]
  (binding [*read-eval* false
            *reader-resolver* (reify clojure.lang.LispReader$Resolver
                                (currentNS [_] 'user)
                                (resolveClass [_ s] s)
                                (resolveAlias [_ s] s)
                                (resolveVar [_ s] s))]
    (let [r (java.io.PushbackReader. (io/reader f))]
      (loop [acc []]
        (let [x (read {:eof ::eof :read-cond :allow} r)]
          (if (= ::eof x) acc (recur (conj acc x))))))))

(defn- reaches? [form]
  (cond (seq? form)  (or (contains? stateful (first form)) (some reaches? form))
        (coll? form) (some reaches? form)
        :else        false))

(defn- offenders []
  (for [root roots
        f    (file-seq (io/file root))
        :when (str/ends-with? (str f) ".clj")
        form (forms f)
        :when (and (seq? form) (#{'def 'defonce} (first form)))
        :let  [[_ nm & more] form
               init (last more)]
        :when (and (reaches? init)
                   (not (:fukan/state (meta nm)))
                   (not (and (seq? init) (str/ends-with? (str (first init)) "cache!"))))]
    (str f " " nm)))

(deftest every-kept-value-is-a-declared-cache-or-declared-state
  (is (empty? (offenders))
      "declare it with `db/cache!` (scope, key, bound), or mark it `:fukan/state` with why it derives nothing"))
