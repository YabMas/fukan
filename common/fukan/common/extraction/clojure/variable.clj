(ns fukan.common.extraction.clojure.variable
  "Clojure grounding for the code vocabulary's `Variable` — the FACT vocabulary (`Var`) and which
   definitions are one.

   Most of what a program defines and is no function is a constant: a schema, a table, a limit. A `Var`
   is one of the few that keep something while the program runs, by any of three signs:

     · it is a `defonce`, which says so itself;
     · it is `^:dynamic`, so what it holds is rebound for a call;
     · what makes it makes state: an atom, a delay, a memoized function, a thread pool.

   The last is read off the calls its definition makes, and `state-making` lists them. A client that a
   library's own function answers is not among them, and neither is what a project's function returns:
   a `def` made by one is read as a constant."
  (:require [clojure.string :as str]
            [fukan.canvas.core.structure :as s :refer [defstructure]]
            [fukan.canvas.core.substrate :as sub]
            [fukan.common.extraction.clojure.module :refer [Ns]]
            [fukan.common.extraction.clojure.operation :as operation]
            [fukan.common.vocab.code.resource :refer [FnName]]
            [fukan.common.vocab.code.variable :refer [Variable]]))

(defstructure Var
  "A definition of the code that keeps something while the program runs, and is no function. `:variable`
   is the name whoever reads it is related to (`Fn :reads-variable`), so what is known here joins with
   who reads it. `:made-with` names what its definition calls as it is made, each function and constructor,
   and those macros that make state. A call inside a function the definition holds is not among them: it
   runs when that function does. One made with nothing holds a constant or nothing yet, for other code to
   put something there."
  {:variable   Variable
   :defined-in Ns
   :dynamic    [:? :boolean]            ; rebound for a call (`^:dynamic`)
   :made-with  [:* FnName]})            ; a constructor is `Class/new`

(def ^:private state-making
  "The functions of Clojure that answer something kept: a reference, or a function or a value that
   remembers what it was once asked."
  (into #{} (map #(str "clojure.core/" %))
        ["atom" "volatile!" "ref" "agent" "promise" "delay" "future" "future-call" "memoize"]))

(defn makes-state?
  "Does calling `callee`, a qualified name as `Var :made-with` holds one, answer something that is kept?
   Of Java, what coordinates threads does, and its HTTP client, which runs some of its own."
  [callee]
  (or (contains? state-making callee)
      (and (str/starts-with? callee "java.util.concurrent.")
           (not (str/starts-with? callee "java.util.concurrent.TimeUnit/")))
      (str/starts-with? callee "java.net.http.HttpClient/")))

(defn extract-variable
  "Build the `Var` of the variable `qualified` (`\"ns/name\"`), in the namespace of id `ns-id`, from
   whether it is `dynamic` and the qualified names of what it is `made-with`. As a root it goes by
   `variable-id`."
  [qualified ns-id {:keys [dynamic made-with]}]
  (sub/->InstanceValue ::Var (subs qualified (inc (count ns-id))) nil
                       (when dynamic {:val/dynamic true})
                       (cond-> [{:rk :variable :card :one :targets [(operation/variable-value qualified)]}
                                {:rk :defined-in :card :one :targets [(sub/->Ref ns-id)]}]
                         (seq made-with) (conj {:rk :made-with :card :many
                                                :targets (mapv #(s/value-literal->iv :fukan.common.vocab.code.resource/FnName %)
                                                               made-with)}))
                       false))

(defn variable-id
  "The natural key of a `Var`. Its own name is a function's key, so it is marked as what it is."
  [qualified]
  (str "var " qualified))
