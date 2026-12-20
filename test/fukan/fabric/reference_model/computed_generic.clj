(ns fukan.fabric.reference-model.computed-generic
  "A small model for a COMPUTED generic: a generic stated of every handler whose instances a
   vocabulary rule answers, one by one, over `fabric-instance-of` — so no judge rules on any of
   them. Beside it a judged generic over the same role, to tell the two apart in the reading.
   `fukan.fabric.computed-generic-test` reads it.

     intent   goal (root) ◀ holder (non-formal)
     design   svc ⊃ a, b, c, d     a ⊃ a1     handlers plays a, b, c     writers plays b

   The rule: a handler's instance of `parted` holds when the handler contains something (a), and
   fails when the handler writes the store and contains nothing (b). It says nothing of c."
  (:require [fukan.canvas.core.structure :refer [defrelation]]
            [fukan.common.vocab.grouping :refer [Grouping]]
            [fukan.common.vocab.role :refer [Role]]
            [fukan.fabric.level :refer [Level]]
            [fukan.fabric.generic :refer [Generic]]
            [fukan.fabric.realizes :refer [Realizes]]))

(Grouping goal "What the change is for.")
(Grouping holder "The pattern: every handler is split into parts.")
(Grouping a1 "A part of a.")
(Grouping a "A handler with a part." {:child [a1]})
(Grouping b "A handler that writes, in one piece.")
(Grouping c "A handler in one piece.")
(Grouping d "Not a handler.")
(Grouping svc "The service." {:child [a b c d]})

(Role handlers "Elements that answer a request." {:plays [a b c]})
(Role writers "Elements that write the store." {:plays [b]})

(Level purpose "Intent." {:member [goal]})
(Level shape "Design." {:above purpose :member [holder svc]})
(Level build "Implementation." {:above shape :produced-on "code"})

(Realizes holder-serves "The pattern serves the change." {:lower holder :upper goal})

(Generic parted "The handler is split into parts."
  {:owner holder :kind "guarantee" :source "computed"
   :select '[(plays ?r ?n) [?r :entity/name "handlers"]]})
(Generic logs "The handler logs every request it answers."
  {:owner holder :kind "guarantee" :source "judged"
   :select '[(plays ?r ?n) [?r :entity/name "handlers"]]})

;; ── the rule answering each instance of `parted` ────────────────────────────
(defrelation :reference-parted-holds
  "An instance of `parted` holds when the element it is about contains something."
  (:sub :fabric-computed-holds)
  [?c ?c]
  [(fabric-instance-of ?c ?g) (identity ?g "fukan.fabric.reference-model.computed-generic/parted")
   (fabric-claim-owner ?c ?o) (contains ?o ?p)])

(defrelation :reference-parted-fails
  "An instance of `parted` fails when the element it is about writes the store and contains
   nothing."
  (:sub :fabric-computed-fails)
  [?c ?c]
  [(fabric-instance-of ?c ?g) (identity ?g "fukan.fabric.reference-model.computed-generic/parted")
   (fabric-claim-owner ?c ?o) (plays ?w ?o) [?w :entity/name "writers"]
   (not-join [?o] (contains ?o ?p))])
