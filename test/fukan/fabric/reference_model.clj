(ns fukan.fabric.reference-model
  "The fabric's REFERENCE MODEL: a small shop on three levels whose claims, links and
   justifications cover every row of the phase-2 calculus. Its ledger is written by
   `fukan.fabric.reference-test`, which also states — by hand — what each node's status must be.

     intent   shop (root)        loyalty (root, its purpose disputed)
                 ▲ r-orders (formal, cancels shop-fast)     ▲ r-points
                 ▲ r-knot                                  │
     design   orders ⊃ cart, book ⊃ page    knot ⊃ knot-part    points    clock
     impl     (the code plane)"
  (:require [fukan.canvas.core.structure :refer [defrelation]]
            [fukan.common.vocab.grouping :refer [Grouping]]
            [fukan.fabric.level :refer [Level]]
            [fukan.fabric.claim :refer [Claim]]
            [fukan.fabric.realizes :refer [Realizes Obligation]]
            [fukan.fabric.justification :refer [Justification]]))

;; ── elements ─────────────────────────────────────────────────────────────────
(Grouping shop "The shop.")
(Grouping loyalty "A loyalty scheme.")
(Grouping page "A page of the order book.")
(Grouping book "The order book." {:child [page]})
(Grouping cart "The cart.")
(Grouping orders "Order handling." {:child [cart book]})
(Grouping knot-part "A part of the cycle.")
(Grouping knot "A unit whose claims justify each other." {:child [knot-part]})
(Grouping points "Points accrual.")
(Grouping clock "The system clock.")

(Level intent "What the shop is for." {:member [shop loyalty]})
(Level design "How it is built." {:above intent
                                  :member [orders cart book page knot knot-part points clock]})
(Level impl "The code." {:above design :produced-on "code"})

;; ── intent claims ────────────────────────────────────────────────────────────
(Claim shop-sells "The shop sells what is in stock." {:owner shop :reads [shop] :kind "guarantee" :source "judged"})
(Claim shop-fast "The shop answers within a second." {:owner shop :reads [shop] :kind "guarantee" :source "judged"})
(Claim loyalty-rewards "Loyal customers are rewarded." {:owner loyalty :reads [loyalty] :kind "guarantee" :source "judged"})

;; ── links ────────────────────────────────────────────────────────────────────
(Realizes r-orders "Orders are how the shop sells." {:lower orders :upper shop :formal true :cancels [shop-fast]})
(Realizes r-points "Points are how loyalty is rewarded." {:lower points :upper loyalty})
(Realizes r-knot "The cycle serves the shop." {:lower knot :upper shop})

;; ── design claims ────────────────────────────────────────────────────────────
(Claim orders-records "Every order is recorded." {:owner orders :reads [orders] :kind "guarantee" :source "judged"})
(Claim orders-consistent "Orders stay consistent." {:owner orders :reads [orders] :kind "guarantee" :source "judged"})
(Claim orders-paid "Every order is paid." {:owner orders :reads [orders] :kind "guarantee" :source "judged"})
(Claim orders-has-parts "Order handling has parts." {:owner orders :reads [orders] :kind "guarantee" :source "computed"})
(Claim orders-unanswered "Order handling is computed somehow." {:owner orders :reads [orders] :kind "guarantee" :source "computed"})
(Claim cart-fails "The cart never loses an item." {:owner cart :reads [cart] :kind "guarantee" :source "judged"})
(Claim cart-totals "The cart totals its items." {:owner cart :reads [cart] :kind "guarantee" :source "judged"})
(Claim cart-assumes-stock "The clock never runs backwards." {:owner cart :reads [clock] :kind "assumption" :source "judged"})
(Claim cart-fast-and-cheap "The cart is fast. The cart is cheap." {:owner cart :reads [cart] :kind "guarantee" :source "judged"})
(Claim book-durable "The book survives a restart." {:owner book :reads [book] :kind "guarantee" :source "judged"})
(Claim book-indexed "The book is indexed by order." {:owner book :reads [book] :kind "guarantee" :source "judged"})
(Claim book-sorted "The book is sorted by time." {:owner book :reads [book] :kind "guarantee" :source "judged"})
(Claim book-assumes-clock "The clock is monotonic." {:owner book :reads [clock] :kind "assumption" :source "judged"})
(Claim book-whole "The book is whole." {:owner book :reads [book] :kind "guarantee" :source "judged"})
(Claim page-ok "Every page is readable." {:owner page :reads [page] :kind "guarantee" :source "judged"})
(Claim cyc-a "A holds because B does." {:owner knot :reads [knot] :kind "guarantee" :source "judged"})
(Claim cyc-b "B holds because A does." {:owner knot-part :reads [knot-part] :kind "guarantee" :source "judged"})
(Claim points-accrue "Points accrue per order." {:owner points :reads [points] :kind "guarantee" :source "judged"})
(Claim floating "Something should be true." {:reads [shop] :kind "guarantee" :source "judged"})

;; ── justifications ───────────────────────────────────────────────────────────
(Justification j-fulfil "Recorded orders are what selling stock means."
  {:owner orders :target (Obligation {:link r-orders :claim shop-sells}) :premises [orders-records]
   :form "fulfilment"})
(Justification j-alt-a "The cart keeps orders consistent."
  {:owner orders :target orders-consistent :premises [cart-fails] :form "composition"})
(Justification j-alt-b "A durable book keeps orders consistent."
  {:owner orders :target orders-consistent :premises [book-durable] :form "composition"})
(Justification j-zero "Indexing needs nothing below it."
  {:owner book :target book-indexed :premises [] :form "composition"})
(Justification j-whole "A book of readable pages is whole."
  {:owner book :target book-whole :premises [page-ok] :form "composition"})
(Justification j-cyc-a "A, from B."
  {:owner knot :target cyc-a :premises [cyc-b] :form "composition"})
(Justification j-cyc-b "B, from A."
  {:owner knot-part :target cyc-b :premises [cyc-a] :form "composition"})

;; ── a computed claim, answered by a vocabulary's own rule ────────────────────
(defrelation :reference-orders-has-parts
  "The reference vocabulary decides `orders-has-parts`: it holds when order handling contains
   something."
  (:sub :fabric-computed-holds)
  [?c ?c]
  [(identity ?c "fukan.fabric.reference-model/orders-has-parts") (fabric-claim-owner ?c ?o) (contains ?o ?p)])
