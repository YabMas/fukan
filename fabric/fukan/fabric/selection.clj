(ns fukan.fabric.selection
  "Which nodes a declared selection chooses, by identity: what the passes over the design and the
   code share (`fukan.fabric.role`, `fukan.fabric.generic`). A node of one build means nothing in
   another, so what a pass chose in one is named by identity, and another build joins the same."
  (:require [fukan.canvas.core.lens :as lens]
            [fukan.cozo.query :as cq]
            [fukan.fabric.produced :as produced]))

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
