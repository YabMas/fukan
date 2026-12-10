(ns fukan.fabric.facts
  "Fabric — FACTS: nodes a caller produced elsewhere, read from a file and put on a plane it names.

   Some of what the fabric reads lives in neither the code nor the canvas. A session harness keeps
   a workstream's intent — its goal, the parts of its Done-when — in records of its own, and the
   fabric must read them at the intent level (v0.7 §6.6), which names a plane. The harness cannot
   run a producer inside fukan, so it writes the nodes as data and this namespace places them:
   `--facts <plane>=<file>` on the `liveness` verb.

   THE TEST holds by construction: a facts file adds nodes and nothing else. It names no rule and
   no law, and a node it describes is an instance of a sort the loaded vocabulary already
   declares — a sort nothing declared is refused, never invented.

   The FORMAT is one EDN vector of nodes, each

     {:sort  :some.ns/Sort       ; a declared structure's tag
      :id    \"…\"                 ; its identity string — what records and mentions join on
      :doc   \"…\"                 ; optional
      :slots {:slot value …}}     ; optional

   A scalar slot takes its value as written. An element slot takes identity strings — one, or a
   vector for a slot holding several — each read as a `Produced` mention (`fukan.fabric.produced`),
   so a node here may name an authored element, another node of the file, or a node a producer
   made, and a name nothing answers to resolves to nothing rather than refusing the build.

   Identities are the caller's to keep stable: a ledger record joins on them as it joins on any
   node's."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [malli.core :as m]
            [malli.error :as me]
            [fukan.canvas.core.structure :as s]
            [fukan.canvas.core.substrate :as sub]
            [fukan.fabric.produced :as produced]))

(def ^:private Id [:string {:min 1}])

(def NodeSchema
  "One node of a facts file."
  [:map {:closed true}
   [:sort :qualified-keyword]
   [:id Id]
   [:doc {:optional true} :string]
   [:slots {:optional true} [:map-of :keyword :any]]])

(def FileSchema
  "A facts file: one vector of nodes."
  [:vector NodeSchema])

(defn- refuse!
  [file msg data]
  (throw (ex-info (str file ": " msg) (merge {:file (str file)} data))))

(defn- mention
  [i]
  (sub/->InstanceValue ::produced/Produced nil nil {:val/id i} [] true))

(defn- node-root
  "`node` as a fact root `[id InstanceValue]`, its slots read against its sort's declaration."
  [file {:keys [sort id doc slots] :as node}]
  (let [sdef (or (s/structure-by-tag sort)
                 (refuse! file (str "the node " id " is a " sort ", which no loaded vocabulary declares")
                          {:node node}))
        slot (fn [rel] (or (first (filter #(= rel (:rel %)) (:slots sdef)))
                           (refuse! file (str "the node " id " fills " rel ", which " sort " has no slot for")
                                    {:node node :slot rel})))
        [scalars clauses]
        (reduce (fn [[sc cl] [rel v]]
                  (let [{:keys [card type-form? target]} (slot rel)]
                    (when (and (#{:one :optional} card) (sequential? v) (next v))
                      (refuse! file (str "the node " id " fills " rel ", which holds one, with " (count v))
                               {:node node :slot rel}))
                    (when (and (= :some card) (sequential? v) (empty? v))
                      (refuse! file (str "the node " id " leaves " rel " empty, which " sort " requires") {:node node :slot rel}))
                    (if type-form?
                      (do (when-not (try (m/validate target v) (catch Exception _ true))
                            (refuse! file (str "the node " id " fills " rel " with " (pr-str v) ", which is not "
                                               (pr-str target))
                                     {:node node :slot rel}))
                          [(assoc sc (keyword "val" (name rel)) v) cl])
                      (let [ids (if (sequential? v) (vec v) [v])]
                        (when-not (every? #(and (string? %) (seq %)) ids)
                          (refuse! file (str "the node " id " names " rel " by something that is not an identity string: "
                                             (pr-str v))
                                   {:node node :slot rel}))
                        [sc (conj cl {:rk rel :card card :targets (mapv mention ids)})]))))
                [{} []]
                slots)]
    (doseq [{:keys [rel card]} (:slots sdef)
            :when (and (#{:one :some} card) (not (contains? slots rel)))]
      (refuse! file (str "the node " id " leaves " rel " empty, which " sort " requires") {:node node :slot rel}))
    [id (sub/->InstanceValue sort id doc scalars clauses false)]))

(defn ^{:malli/schema [:=> [:cat :any] [:vector :any]]}
  read-facts
  "The nodes of the facts file `file`, as fact roots. A file that is not one EDN vector of nodes,
   a sort nothing declares, a slot the sort lacks, a value its slot's type refuses, a required slot
   left empty, several values in a slot holding one, or two nodes sharing an id — each throws,
   naming the file."
  [file]
  (let [nodes (try (edn/read-string (slurp (io/file file)))
                   (catch Exception e (refuse! file (str "not EDN — " (ex-message e)) {})))]
    (when-not (m/validate FileSchema nodes)
      (refuse! file (str "not a facts file — " (pr-str (me/humanize (m/explain FileSchema nodes)))) {}))
    (doseq [[i ns] (group-by :id nodes) :when (next ns)]
      (refuse! file (str "the id " i " names two nodes") {:id i}))
    (mapv #(node-root file %) nodes)))

(defn ^{:malli/schema [:=> [:cat [:map-of :string [:sequential :any]]] [:map-of :string [:vector :any]]]}
  planes
  "`{plane [file …]}` as `{plane roots}`: every file's nodes on the plane it was named for."
  [by-plane]
  (into {} (for [[plane files] by-plane] [plane (vec (mapcat read-facts files))])))
