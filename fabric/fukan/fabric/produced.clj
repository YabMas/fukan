(ns fukan.fabric.produced
  "Fabric — `Produced`: an authored mention of a PRODUCED node, by its identity string.

   A claim about code reads code (`:reads`), and a link may name a produced node as its lower end.
   An authored slot cannot hold a produced node by var — there is none — and a kernel `Ref` to an
   id no producer emitted is refused at assembly. That refusal is right for the code's own
   references and wrong here: a canvas built without `--src` holds no code, and its claims about
   code must still build. So the fabric mentions a produced node the way the ledger does — by its
   `:entity/id`, joined in a rule — and a mention nothing answers to simply resolves to nothing.

   `(fabric-resolves ?x ?n)` is how every fabric rule reads an element slot: an authored target is
   itself, a `Produced` mention is the node carrying its id."
  (:require [fukan.canvas.core.structure :refer [defstructure defrelation]]
            [fukan.cozo.query :as cq]))

(defstructure ^:value Produced
  "A produced node, named by its stable identity (`:entity/id`) — for a Clojure function,
   `<ns>/<name>`."
  {:id :string})

(defrelation :fabric-denotes
  "The `Produced` mention `?x` names the node `?n`."
  [?x ?n]
  [(is ?x ::Produced) [?x :val/id ?i] (identity ?n ?i)])

(defrelation :fabric-resolves
  "An element slot's target `?x`, read as the node `?n` it means: itself when it is a node — authored,
   or a fact a facts file pointed at — the node a `Produced` mention names otherwise."
  [?x ?n]
  [[?x :structure/of ?_k] (not (is ?x ::Produced)) (identity ?x ?i) (identity ?n ?i)]
  [(fabric-denotes ?x ?n)])

(defrelation :fabric-unresolved
  "`?x` is a `Produced` mention nothing in the model answers to."
  [?x]
  [(is ?x ::Produced) (not-join [?x] (fabric-denotes ?x ?n))])

(defn ^{:malli/schema [:=> [:cat :any :any] [:maybe :string]]}
  id-of
  "The identity the node `e` of `db` stands for: its own, or — a `Produced` mention — the identity
   it names. How a pass that chose nodes in one build names them so another build joins the same."
  [db e]
  (let [m    (cq/entity db e)
        sort (str (:structure/of m))]
    ;; the substrate keeps a node's sort as its printed keyword
    (if (= (str ::Produced) (if (.startsWith sort ":") sort (str ":" sort)))
      (:val/id m)
      (:entity/id m))))
