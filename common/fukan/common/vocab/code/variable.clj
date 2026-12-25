(ns fukan.common.vocab.code.variable
  "Code vocab — `Variable`: a name a program keeps something under for as long as it runs, where it is
   read by whoever names it: a pool put there at the start, a cache, a binding that holds for a call.
   A constant is none. The extraction says which functions read one, and a design may name one."
  (:require [fukan.canvas.core.structure :refer [defstructure]]))

(defn read-variable
  "A bare string → `Variable` clauses, so a slot is written with plain names."
  [v]
  [(list 'value v)])

(defstructure ^:value Variable
  "One variable, by its qualified name (`app.db/pool`). A `^:value` structure, so the one a design names
   and the one the code reads are a single node, and naming is a join."
  {:value :string}
  (reader read-variable))
