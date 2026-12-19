(ns fukan.fabric.reference-test
  "The calculus on its reference model (`fukan.fabric.reference-model`). Every expected status is
   written here by hand, from the model's own statements — never read back from the engine.

   The ledger is built in two passes because an acceptance or a verdict ON a rebuttal names the
   rebuttal's digest, and a rebuttal's digest exists only once it is a node."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [fukan.cozo.law :as law]
            [fukan.fabric.support :as f]
            [fukan.fabric.reference-model :as rm]
            [fukan.fabric.reference-model.clean]))

(def ^:private nss '[fukan.fabric.reference-model])

(defn- i [sym] (f/id (ns-resolve 'fukan.fabric.reference-model sym)))

(defn- rebuttal [id aim against t text]
  {:id id :aim (i aim) :against against :by "test" :at (f/at t) :text text})

(def ^:private rebuttals
  [(rebuttal "r-regressed" 'orders-paid :truth 20 "Orders stopped being paid after the refactor.")
   (rebuttal "r-totals" 'cart-totals :truth 15 "Totals look wrong with discounts.")
   (rebuttal "r-sorted" 'book-sorted :truth 15 "Sorting is by insertion, not by time.")
   (rebuttal "r-loyalty" 'loyalty :demand 5 "Loyalty is dropped from the plan.")])

(defn- ledger
  "The reference ledger, against the digests of `db0` (no ledger) and `db1` (the rebuttals only)."
  [db0 db1]
  (let [ev  (fn [id sym verdict t & opts] (apply f/evidence db0 id (i sym) verdict t opts))
        acc (fn [id of read t] {:id id :of of :read read :by "test" :at (f/at t)})]
    (into rebuttals
          [(ev "e-shop-sells" 'shop-sells :holds 10)
           (ev "f-shop-sells" 'shop-sells :holds 10 :aspect :form)
           (ev "e-shop-fast" 'shop-fast :holds 10)
           (ev "e-loyalty-rewards" 'loyalty-rewards :holds 10)
           (ev "e-points-accrue" 'points-accrue :holds 10)
           (ev "e-orders-records" 'orders-records :holds 10)
           ;; a regression: held, then failed — and the failing judge raised a rebuttal (above)
           (ev "e-orders-paid-1" 'orders-paid :holds 10)
           (ev "e-orders-paid-2" 'orders-paid :fails 20)
           (ev "e-cart-fails" 'cart-fails :fails 10)
           ;; a rebuttal CLEARED by newer evidence on it that fails
           (ev "e-cart-totals" 'cart-totals :holds 10)
           (f/evidence db1 "e-r-totals" "r-totals" :fails 16)
           ;; an acceptance at a digest the assumption no longer has: it has lapsed
           (acc "a-stock" (i 'cart-assumes-stock) "a digest this claim had before it was reworded" 10)
           ;; true but compound: form fails
           (ev "e-fast-cheap" 'cart-fast-and-cheap :holds 10)
           (ev "f-fast-cheap" 'cart-fast-and-cheap :fails 11 :aspect :form)
           (ev "e-book-durable" 'book-durable :holds 10)
           ;; a rebuttal ACCEPTED
           (ev "e-book-sorted" 'book-sorted :holds 10)
           (acc "a-sorted" "r-sorted" (f/digest db1 "r-sorted") 16)
           ;; an assumption accepted at its current digest
           (acc "a-clock" (i 'book-assumes-clock) (f/digest db0 (i 'book-assumes-clock)) 10)
           (ev "e-page-ok" 'page-ok :fails 10)
           ;; the justifications' own verdicts
           (ev "e-j-fulfil" 'j-fulfil :holds 10)
           (ev "e-j-alt-a" 'j-alt-a :holds 10)
           (ev "e-j-alt-b" 'j-alt-b :holds 10)
           (ev "e-j-zero" 'j-zero :holds 10)
           (ev "e-j-whole" 'j-whole :holds 10)
           (ev "e-j-cyc-a" 'j-cyc-a :holds 10)
           (ev "e-j-cyc-b" 'j-cyc-b :holds 10)
           ;; an orphan: its subject is gone
           (f/evidence db0 "e-orphan" "fukan.fabric.reference-model/gone" :holds 10
                       :subject-digest "whatever it was")])))

(defonce ^:private model
  (delay
    (let [db0 (f/build nss [])
          db1 (f/build nss rebuttals)]
      (f/build nss (ledger db0 db1)))))

(defn- db [] @model)

(deftest claim-statuses
  (testing "live: wanted and met — by its own verdict, through one of two justifications, through a
            zero-premise one, by a computed rule, despite a rebuttal cleared or accepted"
    (is (= #{"shop-sells" "shop-fast" "orders-records" "orders-consistent" "orders-has-parts"
             "cart-totals" "book-durable" "book-indexed" "book-sorted" "book-assumes-clock"}
           (f/names (db) :live))))
  (testing "due: wanted and not met"
    (is (= #{"orders-paid" "orders-unanswered" "cart-fails" "cart-assumes-stock"
             "cart-fast-and-cheap" "book-whole" "page-ok" "cyc-a" "cyc-b"}
           (f/names (db) :due))))
  (testing "moot: a claim of an element whose purpose was disputed, and of what realizes it"
    (is (= #{"loyalty-rewards" "points-accrue"} (f/names (db) :moot))))
  (testing "unassigned: no owner, so neither wanted nor moot"
    (is (= #{"floating"} (f/names (db) :unassigned)))))

(deftest root-causes
  (testing "a due node is a root cause unless a justification for it is merely waiting on a
            premise. Neither half of a two-claim cycle is a root: each waits on the other — and
            L6 refuses the cycle. A compound claim is a root by its form."
    (is (= #{"orders-paid" "orders-unanswered" "cart-fails" "cart-assumes-stock"
             "cart-fast-and-cheap" "page-ok"}
           (f/names (db) :rootcause)))
    (is (= #{"book-whole" "cyc-a" "cyc-b" "orders-consistent"} (f/names (db) :waiting)))))

(deftest obligations
  (testing "a formal link passes every claim it does not cancel; the one passed is met by fulfilment"
    (is (= #{["r-orders" "shop-sells"]} (f/pairs (db) :obligation)))
    (is (= #{["r-orders" "shop-sells"]} (f/pairs (db) :live-ob)))
    (is (empty? (f/pairs (db) :due-ob)))
    (is (empty? (f/pairs (db) :moot-ob)))))

(deftest rebuttals-and-acceptances
  (is (= #{"r-regressed" "r-loyalty"} (f/names (db) :open)))
  (is (= #{"r-totals" "r-sorted"} (f/names (db) :cleared)))
  (testing "an acceptance at a digest the node no longer has does not count"
    (is (= #{"book-assumes-clock" "r-sorted"} (f/names (db) :accepted)))))

(deftest unit-statuses
  (testing "activated: owns a root cause, or must answer an open rebuttal"
    (is (= #{"orders" "cart" "page" "loyalty"} (f/names (db) :activated))))
  (testing "exposed: owns only consequences"
    (is (= #{"book" "knot" "knot-part"} (f/names (db) :exposed))))
  (testing "reoriented: owns something moot"
    (is (= #{"loyalty" "points"} (f/names (db) :reoriented)))))

(deftest flags
  (is (= #{"cart-fast-and-cheap"} (f/names (db) :compound)))
  (is (= #{"shop-sells" "cart-fast-and-cheap"} (f/names (db) :formed)))
  (is (= #{"e-orphan"} (f/names (db) :orphan)))
  (is (= #{"orders-unanswered"} (f/names (db) :computed-unanswered)))
  (testing "L10: guarantees below the top that serve no obligation and no guarantee above them"
    (is (= #{"orders-consistent" "orders-paid" "orders-has-parts" "orders-unanswered" "cart-totals"
             "cart-fast-and-cheap" "book-indexed" "book-sorted" "book-whole" "points-accrue"}
           (f/names (db) :irrelevant)))))

(deftest laws
  (testing "the cycle is refused twice over — its support is not well-founded, and its second half
            argues from a claim of its whole, which is no part of it. Nothing else offends."
    (is (= #{[:fabric/support-cyclic #{"cyc-a" "cyc-b"}]
             [:fabric/composition-form #{"j-cyc-b"}]}
           (set (for [v (law/check (db))]
                  [(:key v) (set (map (fn [row] (:entity/name (fukan.cozo.query/entity (db) (first row))))
                                      (:offenders v)))]))))))

(deftest the-liveness-report
  (let [r   ((requiring-resolve 'fukan.fabric.liveness/report) (db) {:code? true})
        row (fn [nm] (first (filter #(= (str "fukan.fabric.reference-model/" nm) (:node %)) (:nodes r))))]
    (testing "a due node says whether it is a root cause, and why"
      (is (= {:status :due :root-cause true :why [{:because :failed} {:because :rebutted :by ["r-regressed"]}]}
             (select-keys (row "orders-paid") [:status :root-cause :why])))
      (is (= {:status :due :root-cause false
              :why [{:because :premise-not-met :justification "fukan.fabric.reference-model/j-whole"
                     :premises ["fukan.fabric.reference-model/page-ok"]}]}
             (select-keys (row "book-whole") [:status :root-cause :why])))
      (is (= [{:because :unaccepted}] (:why (row "cart-assumes-stock"))))
      (is (= [{:because :compound}] (:why (row "cart-fast-and-cheap")))))
    (testing "an obligation is a node of its own"
      (is (= :live (:status (first (filter #(= :obligation (:kind %)) (:nodes r)))))))
    (testing "the compound claim carries its mechanical sign; the unit owning a moot claim and an
              open demand rebuttal is listed once"
      (is (= [{:claim "fukan.fabric.reference-model/cart-fast-and-cheap" :signs [:several-sentences]}]
             (get-in r [:flags :compound])))
      (is (= 1 (count (filter #(= "loyalty" (:name %)) (:units r))))))
    (testing "something is due, so the verb answers 1"
      (is (false? ((requiring-resolve 'fukan.fabric.liveness/quiet?) r))))))

(deftest the-reading-reports-the-fabric-s-laws
  (let [report (requiring-resolve 'fukan.fabric.liveness/report)
        quiet? (requiring-resolve 'fukan.fabric.liveness/quiet?)
        r      (report (db) {:code? true})]
    (testing "every fabric law the model breaks is a row, its offenders named — the same two `check`
              finds, read over the model the reading holds"
      (is (= #{[:fabric/support-cyclic #{["cyc-a"] ["cyc-b"]}]
               [:fabric/composition-form #{["j-cyc-b"]}]}
             (set (for [l (:laws r)] [(:key l) (set (:offenders l))]))))
      (is (every? #(and (:structure %) (string? (:law %)) (seq (:vars %))) (:laws r)))
      (is (= {:laws 2 :laws-undecided 0} (select-keys (:counts r) [:laws :laws-undecided]))))
    (testing "only the fabric tier's laws: no row is of a structure another tier declares"
      (is (every? #(str/starts-with? (namespace (:structure %)) "fukan.fabric") (:laws r))))
    (testing "a broken law is a reading, never a refusal: with nothing due and nothing flagged the
              verb answers 0 whatever `:laws` holds"
      (is (seq (:laws r)))
      (is (true? (quiet? (assoc r :nodes [] :flags {})))))
    (testing "the text says it"
      (is (str/includes? ((requiring-resolve 'fukan.fabric.liveness/text) r) "law broken")))))

(deftest a-model-breaking-no-fabric-law-reads-no-laws
  (let [r ((requiring-resolve 'fukan.fabric.liveness/report)
           (f/build '[fukan.fabric.reference-model.clean] []) {:code? false})]
    (is (seq (:nodes r)) "the model has claims to read")
    (is (= [] (:laws r)))
    (is (= {:laws 0 :laws-undecided 0} (select-keys (:counts r) [:laws :laws-undecided])))))

(deftest a-law-not-decided-is-said-and-the-reading-answers
  (let [report (requiring-resolve 'fukan.fabric.liveness/report)
        r      (binding [law/*law-budget-ms* 0] (report (db) {:code? true}))
        undecided (filter :undecided (:laws r))]
    (testing "a law that outran its budget is a row naming the law and why, never a throw"
      (is (seq undecided))
      (is (every? #(and (:structure %) (:law %) (= :over-budget (:undecided %)) (:reason %)) undecided))
      (is (= (count undecided) (get-in r [:counts :laws-undecided]))))
    (testing "and the rest of the reading is there"
      (is (seq (:nodes r))))))

(deftest form-signs
  (let [signs (requiring-resolve 'fukan.fabric.liveness/form-signs)]
    (is (= [] (signs "Every order is recorded.")))
    (is (= [:several-sentences] (signs "The cart is fast. The cart is cheap.")))
    (is (= [:conjunction] (signs "The cart is fast, and it is cheap.")))))

(deftest every-tier-relation-is-prefixed
  ;; relation names are global, so a bare `due` or `unit` would collide with any consumer's slot
  (let [tier (for [sd ((requiring-resolve 'fukan.canvas.core.structure/all-structures))
                   :when (and (:relation-element sd)
                              (some-> (:ns sd) (.startsWith "fukan.fabric."))
                              (not (.startsWith ^String (:ns sd) "fukan.fabric.reference-model")))]
               (name (:tag sd)))]
    (is (seq tier))
    (is (empty? (remove #(.startsWith ^String % "fabric-") tier)))))

(deftest a-held-calculus-answers-as-a-derived-one
  ;; the report reads the calculus with its strata held (`cq/with-held`): holding may change what a
  ;; question costs, never what it answers — every status relation, held or not, the same rows
  (let [cq     (requiring-resolve 'fukan.cozo.query/with-held)
        strata @(requiring-resolve 'fukan.fabric.liveness/strata)
        unary  '[holds met wanted live due moot rootcause compound formed rebutted disputed open
                 activated exposed reoriented unassigned irrelevant orphan unaccounted
                 computed-unanswered]
        binary '[live-ob due-ob moot-ob rootcause-ob met-ob wanted-ob]
        read   (fn [db] (merge (into {} (for [r unary] [r (f/names db r)]))
                               (into {} (for [r binary] [r (f/pairs db r)]))))
        db     (db)
        plain  (read db)]
    (is (some seq (vals plain)) "the reference model answers something in these relations")
    (is (= plain (cq db strata #(read db))))
    (testing "and releases what it held: the same questions afterwards answer the same"
      (is (= plain (read db))))))

;; holding pays only when a program READS the stored rows. A held relation with one definition was
;; once folded back into its body wherever it was called — by the vocabulary index, compiled with
;; nothing held — so every program reaching it derived it again, and answered the same: the test
;; above could not see it. On nido's reading that was a third of the reading's time.
(deftest a-held-relation-is-read-not-derived-again
  (let [with-held (requiring-resolve 'fukan.cozo.query/with-held)
        held      (requiring-resolve 'fukan.cozo.query/*held*)
        compiled  (requiring-resolve 'fukan.cozo.query/compiled)
        arity-of  (requiring-resolve 'fukan.cozo.query/arity-of)
        rname     (requiring-resolve 'fukan.cozo.query/rname)
        strata    @(requiring-resolve 'fukan.fabric.liveness/strata)
        db        (db)]
    (with-held db strata
      (fn []
        (doseq [s strata
                :let [vs  (mapv #(symbol (str "?h" %)) (range (arity-of s)))
                      rel (:rel (get @held (rname s)))
                      {:keys [program]} (compiled (vec (concat [:find] vs [:where (apply list s vs)])) db nil)]]
          (is (str/includes? program (str "*" rel "[")) (str s " is read from the rows held for it")))))))

(deftest the-printed-reading-reads-back-as-the-reading
  (let [r   ((requiring-resolve 'fukan.fabric.liveness/report) (db) {:code? true})
        out ((requiring-resolve 'fukan.fabric.liveness/edn) r)]
    (is (= r (edn/read-string out)))
    (is (< 1 (count (str/split-lines out))) "an entry to a line, not one line")))
