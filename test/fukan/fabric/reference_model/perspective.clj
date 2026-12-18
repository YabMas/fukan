(ns fukan.fabric.reference-model.perspective
  "A small model for PERSPECTIVE-RELATIVE interiors: the same part inside its container from one
   perspective and standing alone from another, the same claim clean from one and refused from the
   other, assumptions, composition parts and a discharge's neighbours per perspective, and a perspective-free boundary every
   perspective honours. `fukan.fabric.perspective-test` reads it.

     design   team ⊃ desk ⊃ drawer   (desk stands alone from `audit`, not from `daily`)
              vault ⊃ safe           (safe stands alone from every perspective)
              shop                   (assumes things outside itself: `book` from `audit`, `ink` from none)
              cabinet ⊃ shelf        (owns nothing, and has an interior all the same)
     perspectives   audit, daily — ordinary elements, nothing marks them; a claim or a
                    justification may be read from both, and must then hold from each"
  (:require [fukan.canvas.core.structure :refer [defrelation]]
            [fukan.common.vocab.grouping :refer [Grouping]]
            [fukan.fabric.level :refer [Level]]
            [fukan.fabric.claim :refer [Claim]]
            [fukan.fabric.justification :refer [Justification]]))

(Grouping goal "What the system is for.")
(Grouping drawer "Where the desk keeps its papers.")
(Grouping desk "One desk of the team." {:child [drawer]})
(Grouping team "A team." {:child [desk]})
(Grouping safe "A part that stands alone from everywhere.")
(Grouping vault "A container whose part stands alone." {:child [safe]})
(Grouping shop "A shop.")
(Grouping book "A ledger book outside the shop.")
(Grouping ink "Ink outside the shop.")
(Grouping shelf "A shelf of the cabinet.")
(Grouping cabinet "A container that owns and answers for nothing." {:child [shelf]})
(Grouping audit "The auditor's perspective: each desk answers for itself.")
(Grouping daily "The day-to-day perspective: the team works as one.")

(Level purpose "Intent." {:member [goal]})
(Level shape "Design." {:above purpose :member [team vault shop book ink cabinet]})
(Level build "Implementation." {:above shape :produced-on "code"})

;; team: the same read, three ways
(Claim team-drawer-daily "The team files every paper in a drawer." {:owner team :reads [drawer] :kind "guarantee" :source "judged" :perspective [daily]})
(Claim team-drawer-audit "The team vouches for each drawer's papers." {:owner team :reads [drawer] :kind "guarantee" :source "judged" :perspective [audit]})
(Claim team-drawer-plain "The team's drawers are never empty." {:owner team :reads [drawer] :kind "guarantee" :source "judged"})
(Claim team-whole-daily "The team answers as one." {:owner team :reads [team] :kind "guarantee" :source "judged" :perspective [daily]})
(Claim team-whole-audit "The team answers for its own conduct." {:owner team :reads [team] :kind "guarantee" :source "judged" :perspective [audit]})
(Claim team-drawer-both "The team's drawers hold from both views." {:owner team :reads [drawer] :kind "guarantee" :source "judged" :perspective [daily audit]})
(Claim team-whole-both "The team answers from both views." {:owner team :reads [team] :kind "guarantee" :source "judged" :perspective [daily audit]})
(Claim desk-holds-audit "The desk keeps its own books." {:owner desk :reads [desk] :kind "guarantee" :source "judged" :perspective [audit]})
(Claim drawer-slides "The drawer opens." {:owner drawer :reads [drawer] :kind "guarantee" :source "judged"})
(Claim drawer-sticks "The drawer is not forced." {:owner drawer :reads [drawer] :kind "assumption" :source "judged"})

;; vault: a boundary from every perspective
(Claim vault-safe-daily "The vault checks the safe daily." {:owner vault :reads [safe] :kind "guarantee" :source "judged" :perspective [daily]})
(Claim vault-whole "The vault is locked." {:owner vault :reads [vault] :kind "guarantee" :source "judged"})

;; shop: assumptions per perspective
(Claim shop-relies-book "The auditor's book is kept." {:owner shop :reads [book] :kind "assumption" :source "judged" :perspective [audit]})
(Claim shop-keeps-book-audit "Every sale is in the auditor's book." {:owner shop :reads [book] :kind "guarantee" :source "judged" :perspective [audit]})
(Claim shop-keeps-book "Every sale is in the book." {:owner shop :reads [book] :kind "guarantee" :source "judged"})
(Claim shop-relies-ink "There is ink." {:owner shop :reads [ink] :kind "assumption" :source "judged"})
(Claim shop-inks-daily "Every receipt is printed." {:owner shop :reads [ink] :kind "guarantee" :source "judged" :perspective [daily]})

;; a composition argues an assumption of a part from a part's guarantee: drawer is a part of team
;; from `daily` and under no perspective, but not from `audit`
(Justification team-argues-daily "A drawer that opens is not forced." {:owner team :target drawer-sticks :premises [drawer-slides] :form "composition" :perspective [daily]})
(Justification team-argues-audit "A drawer that opens is not forced, says the auditor." {:owner team :target drawer-sticks :premises [drawer-slides] :form "composition" :perspective [audit]})
(Justification team-argues-both "A drawer that opens is not forced, from both views." {:owner team :target drawer-sticks :premises [drawer-slides] :form "composition" :perspective [daily audit]})
(Justification team-argues-plain "A drawer that opens is not forced, plainly." {:owner team :target drawer-sticks :premises [drawer-slides] :form "composition"})

;; a discharge rests a rely on guarantees of what it reads or a part of it, read from the
;; discharge's perspective: the shop relies on the team, and the drawer is a part of the team from
;; `daily` and under no perspective, but not from `audit`
(Claim shop-relies-team "The team's papers are filed." {:owner shop :reads [team] :kind "assumption" :source "judged"})
(Justification shop-discharges-daily "A drawer that opens files the team's papers." {:owner shop :target shop-relies-team :premises [drawer-slides] :form "discharge" :perspective [daily]})
(Justification shop-discharges-audit "A drawer that opens files the team's papers, says the auditor." {:owner shop :target shop-relies-team :premises [drawer-slides] :form "discharge" :perspective [audit]})
(Justification shop-discharges-plain "A drawer that opens files the team's papers, plainly." {:owner shop :target shop-relies-team :premises [drawer-slides] :form "discharge"})

(defrelation :perspective-model-desk-alone
  "The reference vocabulary declares `desk` a boundary from `audit` — and from nowhere else."
  (:sub :fabric-boundary-from)
  [?x ?p]
  [(identity ?x "fukan.fabric.reference-model.perspective/desk")
   (identity ?p "fukan.fabric.reference-model.perspective/audit")])

(defrelation :perspective-model-safe-sealed
  "The reference vocabulary declares `safe` a boundary from every perspective."
  (:sub :fabric-boundary)
  [?x ?x]
  [(identity ?x "fukan.fabric.reference-model.perspective/safe")])
