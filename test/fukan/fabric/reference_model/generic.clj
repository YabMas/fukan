(ns fukan.fabric.reference-model.generic
  "A small model for GENERIC claims: a holder whose generic is stated of the handlers of a
   service, its instances — one per handler, one judged, one not, one disputed — a generic whose
   holder nothing wants, generics judged for form, a role the handlers play, and instances the
   laws refuse. `fukan.fabric.generic-test` reads it.

     intent   goal (root) ◀ holder (non-formal)        idle (wanted by nothing)
     design   svc ⊃ a, b, c, d, e     handlers plays a, b"
  (:require [fukan.common.vocab.grouping :refer [Grouping]]
            [fukan.common.vocab.role :refer [Role]]
            [fukan.fabric.level :refer [Level]]
            [fukan.fabric.claim :refer [Claim]]
            [fukan.fabric.generic :refer [Generic]]
            [fukan.fabric.realizes :refer [Realizes]]))

(Grouping goal "What the change is for.")
(Grouping holder "The pattern: every handler logs.")
(Grouping idle "A pattern nothing wants yet.")
(Grouping a "A handler.")
(Grouping b "A handler.")
(Grouping c "A handler.")
(Grouping d "A handler.")
(Grouping e "A handler.")
(Grouping svc "The service." {:child [a b c d e]})

(Role handlers "Elements that answer a request." {:plays [a b]})

(Level purpose "Intent." {:member [goal]})
(Level shape "Design." {:above purpose :member [holder idle svc]})
(Level build "Implementation." {:above shape :produced-on "code"})

(Realizes holder-serves "The pattern serves the change." {:lower holder :upper goal})

;; ── generics ─────────────────────────────────────────────────────────────────
(Generic logs "The handler logs every request it answers."
  {:owner holder :kind "guarantee" :source "judged" :select '[(plays ?r ?n)]})
(Generic terse "The handler answers in one line."
  {:owner holder :kind "guarantee" :source "judged" :select '[(plays ?r ?n)]})
(Generic bundled "The handler is fast. The handler is small."
  {:owner holder :kind "guarantee" :source "judged" :select '[(plays ?r ?n)]})
(Generic dormant "The handler is retired."
  {:owner idle :kind "guarantee" :source "judged" :select '[(plays ?r ?n)]})
(Generic unselected "The handler is documented."
  {:owner holder :kind "guarantee" :source "judged"})

;; ── instances ────────────────────────────────────────────────────────────────
(Claim logs-a "The handler logs every request it answers." {:instance-of logs :owner a :reads [a] :kind "guarantee" :source "judged"})
(Claim logs-b "The handler logs every request it answers." {:instance-of logs :owner b :reads [b] :kind "guarantee" :source "judged"})
(Claim logs-c "The handler logs every request it answers." {:instance-of logs :owner c :reads [c] :kind "guarantee" :source "judged"})
(Claim terse-a "The handler answers in one line." {:instance-of terse :owner a :reads [a] :kind "guarantee" :source "judged"})
(Claim bundled-a "The handler is fast. The handler is small." {:instance-of bundled :owner a :reads [a] :kind "guarantee" :source "judged"})
(Claim dormant-a "The handler is retired." {:instance-of dormant :owner a :reads [a] :kind "guarantee" :source "judged"})

;; ── instances the laws refuse ────────────────────────────────────────────────
(Claim logs-d-wide "The handler logs every request it answers." {:instance-of logs :owner d :reads [d svc] :kind "guarantee" :source "judged"})
(Claim logs-e "The handler logs every request it answers." {:instance-of logs :owner e :reads [e] :kind "assumption" :source "judged"})
(Claim logs-e-again "The handler logs every request it answers." {:instance-of logs :owner e :reads [e] :kind "assumption" :source "judged"})
