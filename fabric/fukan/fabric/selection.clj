(ns fukan.fabric.selection
  "Which nodes a declared selection chooses, by identity: what the passes over the design and the
   code share (`fukan.fabric.role`, `fukan.fabric.generic`). A node of one build means nothing in
   another, so what a pass chose in one is named by identity, and another build joins the same."
  (:require [clojure.string :as str]
            [fukan.canvas.core.lens :as lens]
            [fukan.canvas.core.structure :as s]
            [fukan.cozo.query :as cq]
            [fukan.fabric.produced :as produced]
            [lexicon.condition :as condition]))

(defn ^{:malli/schema [:=> [:cat [:sequential :any] [:set :keyword] [:set :string]] :any]}
  reading-through
  "What the selection `form` names that it may not read, or nil: a relation of the fabric's own
   (`fabric-…`), a rule whose short name is in `rules` or the closure of one, or a sort of `sorts`,
   named or written out."
  [form sorts rules]
  (let [clauses (condition/every-clause (s/expand-clauses form))
        {:keys [calls] of :sorts} (condition/words clauses)
        forbidden? (fn [rule] (or (str/starts-with? (name rule) "fabric-")
                                  (rules (str/replace (name rule) #"(?<=.)\+$" ""))))]
    (or (first (filter forbidden? (concat calls (filter symbol? of))))
        (some sorts (concat (filter keyword? of) (mapcat condition/terms clauses))))))

(defn- id-of
  "The identity the node `e` of `db` stands for: its own, or — a `Produced` mention — the identity
   it names."
  [db e]
  (let [m    (cq/entity db e)
        sort (str (:structure/of m))]
    ;; the substrate keeps a node's sort as its printed keyword
    (if (= (str ::produced/Produced) (if (.startsWith sort ":") sort (str ":" sort)))
      (:val/id m)
      (:entity/id m))))

(defn ^{:malli/schema [:=> [:cat :any [:sequential :any]] [:set :string]]}
  chosen
  "The identities of the nodes the selection `form` (datalog clauses binding `?n`) chooses in `db`,
   sorted. A node with no identity is none of them."
  [db form]
  (into (sorted-set) (keep #(id-of db %)) (lens/focus-nodes db form)))
