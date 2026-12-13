(ns fukan.fabric.reference-model.generic
  "A small model for GENERIC claims and the instantiation pass: a holder whose generics are stated
   of the elements playing a role, a generic stated of every element playing any role, one whose
   holder nothing wants, generics judged for form, and a generic with no selection. No instance is
   written here: the pass makes them. `fukan.fabric.generic-test` reads it.

     intent   goal (root) ◀ holder (non-formal)        idle (wanted by nothing)
     design   svc ⊃ a, b, c, d       handlers plays a, b, c      writers plays a"
  (:require [fukan.common.vocab.grouping :refer [Grouping]]
            [fukan.common.vocab.role :refer [Role]]
            [fukan.fabric.level :refer [Level]]
            [fukan.fabric.generic :refer [Generic]]
            [fukan.fabric.realizes :refer [Realizes]]))

(Grouping goal "What the change is for.")
(Grouping holder "The pattern: every handler logs.")
(Grouping idle "A pattern nothing wants yet.")
(Grouping a "A handler that writes.")
(Grouping b "A handler.")
(Grouping c "A handler.")
(Grouping d "Not a handler.")
(Grouping svc "The service." {:child [a b c d]})

(Role handlers "Elements that answer a request." {:plays [a b c]})
(Role writers "Elements that write the store." {:plays [a]})

(Level purpose "Intent." {:member [goal]})
(Level shape "Design." {:above purpose :member [holder idle svc]})
(Level build "Implementation." {:above shape :produced-on "code"})

(Realizes holder-serves "The pattern serves the change." {:lower holder :upper goal})

(Generic logs "The handler logs every request it answers."
  {:owner holder :kind "guarantee" :source "judged"
   :select '[(plays ?r ?n) [?r :entity/name "handlers"]]})
(Generic terse "The handler answers in one line."
  {:owner holder :kind "guarantee" :source "judged"
   :select '[(plays ?r ?n) [?r :entity/name "handlers"]]})
(Generic bundled "The handler is fast. The handler is small."
  {:owner holder :kind "guarantee" :source "judged"
   :select '[(plays ?r ?n) [?r :entity/name "handlers"]]})
(Generic traced "Whatever plays a part is traced."
  {:owner holder :kind "guarantee" :source "judged" :select '[(plays ?r ?n)]})
(Generic dormant "The handler is retired."
  {:owner idle :kind "guarantee" :source "judged"
   :select '[(plays ?r ?n) [?r :entity/name "handlers"]]})
(Generic unselected "The handler is documented."
  {:owner holder :kind "guarantee" :source "judged"})
