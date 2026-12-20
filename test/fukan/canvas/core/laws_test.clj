(ns fukan.canvas.core.laws-test
  "Law combinators: each shape's positive + negative case, including negation over a
   WHOLLY-EMPTY relation — the case datascript's inline not-join got wrong (forcing the
   old hand-rolled negation rules) and Cozo's stratified not-join handles directly."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.cozo.build :as build]
            [fukan.cozo.query :as cq]
            ;; loaded for its side-effect: registers the Cozo check engine so law/check dispatches to it
            [fukan.cozo.law :as law]
            [fukan.canvas.core.structure :as s :refer [defstructure]]
            ;; loaded for their side-effect: register the correspondence demand laws + the Fn/Ns codomain
            ;; structures the self-model correspondence maps Operation/Module INTO
            [fukan.common.extraction.clojure.operation]
            [fukan.common.extraction.clojure.module]))

(defn- laws [db] (set (map :law (law/check db))))

;; ── fixtures ──────────────────────────────────────────────────────────────────

(defstructure LDoc
  "matched-by subject: every flagged doc must be approved by a Reviewer."
  {:flag [:? :boolean]}
  (law "every flagged doc is approved by a reviewer"
    (matched-by :approves :from LReviewer :when {:flag true})
    {:key :laws-test/every-flagged-doc-is-approved-by}))

(defstructure LReviewer "Its approvals count."     {:approves [:* LDoc]})
(defstructure LBot      "Its approvals do NOT."    {:approves [:* LDoc]})

(defstructure LRef
  "has subject: a \"ref\"-kinded instance must carry :names."
  {:kind  :string
   :names [:? LDoc]}
  (law "a ref names a target" (has :names :when {:kind "ref"})
    {:key :laws-test/a-ref-names-a-target}))

(defstructure LProj
  "has-any subject: maps or wraps — never neither."
  {:maps  [:* LDoc]
   :wraps [:? LProj]}
  (law "a proj maps or wraps" (has-any :maps :wraps) {:key :laws-test/a-proj-maps-or-wraps}))

(defstructure LSrc "target-condition target." {:polarity :string})
(defstructure LLift
  "target subject: may only lift code-up sources."
  {:lifts LSrc}
  (law "lifts only code-up" (target :lifts {:polarity "code-up"})
    {:key :laws-test/lifts-only-code-up}))

(defstructure LOwned
  "at-most-one subject: a unique owner."
  (law "at most one owner" (at-most-one :owns) {:key :laws-test/at-most-one-owner}))
(defstructure LOwner "owner" {:owns [:* LOwned]})

;; ── matched-by ────────────────────────────────────────────────────────────────

(LDoc ^{:name "orphan"} mb-orphan {:flag true})   ; flagged, NO approvals anywhere

(LDoc ^{:name "ok"} mb-ok-doc {:flag true})
(LReviewer ^{:name "rev"} mb-rev {:approves [mb-ok-doc]})

(LDoc ^{:name "botted"} mb-bot-doc {:flag true})
(LBot ^{:name "bot"} mb-bot {:approves [mb-bot-doc]})

(LDoc ^{:name "plain"} mb-plain)              ; unflagged, unapproved — fine

(deftest matched-by-fires-on-the-wholly-empty-relation
  (testing "THE gotcha case: no :approves relation exists at all — must still fire"
    (is (contains? (laws (build/vars->cozo [#'mb-orphan]))
                   "every flagged doc is approved by a reviewer"))))

(deftest matched-by-satisfied-by-the-right-counterpart
  (is (not (contains? (laws (build/vars->cozo [#'mb-ok-doc #'mb-rev]))
                      "every flagged doc is approved by a reviewer"))))

(deftest matched-by-from-filters-the-counterpart-kind
  (testing "an approval from a Bot does not satisfy :from LReviewer"
    (is (contains? (laws (build/vars->cozo [#'mb-bot-doc #'mb-bot]))
                   "every flagged doc is approved by a reviewer"))))

(deftest matched-by-when-filters-the-subjects
  (is (not (contains? (laws (build/vars->cozo [#'mb-plain]))
                      "every flagged doc is approved by a reviewer"))))

;; ── has ───────────────────────────────────────────────────────────────────────

(LRef ^{:name "bare"} h-bare {:kind "ref"})                ; ref without names
(LDoc ^{:name "t"} h-named-t)
(LRef ^{:name "named"} h-named {:kind "ref" :names h-named-t})
(LRef ^{:name "plain"} h-plain {:kind "plain"})            ; not a ref — exempt

(deftest has-fires-when-the-relation-is-absent
  (is (contains? (laws (build/vars->cozo [#'h-bare])) "a ref names a target")))

(deftest has-satisfied-and-when-scoped
  (let [db (build/vars->cozo [#'h-named #'h-named-t #'h-plain])]
    (is (not (contains? (laws db) "a ref names a target")))))

;; ── has-any ───────────────────────────────────────────────────────────────────

(LProj ^{:name "neither"} ha-neither)
(LDoc ^{:name "d"} ha-doc)
(LProj ^{:name "mapper"} ha-mapper {:maps [ha-doc]})
(LProj ^{:name "wrapper"} ha-wrapper {:wraps ha-mapper})

(deftest has-any-fires-only-when-every-alternative-is-absent
  (is (contains? (laws (build/vars->cozo [#'ha-neither])) "a proj maps or wraps"))
  (let [db (build/vars->cozo [#'ha-doc #'ha-mapper #'ha-wrapper])]
    (is (not (contains? (laws db) "a proj maps or wraps")))))

;; ── target ────────────────────────────────────────────────────────────────────

(LSrc ^{:name "up"}   t-up   {:polarity "code-up"})
(LSrc ^{:name "down"} t-down {:polarity "design-down"})
(LLift ^{:name "good"} t-good {:lifts t-up})
(LLift ^{:name "bad"}  t-bad  {:lifts t-down})

(deftest target-checks-the-relations-targets
  (is (not (contains? (laws (build/vars->cozo [#'t-up #'t-good])) "lifts only code-up")))
  (is (contains? (laws (build/vars->cozo [#'t-down #'t-bad])) "lifts only code-up")))

;; ── at-most-one ───────────────────────────────────────────────────────────────

(LOwned ^{:name "x"} amo-x)
(LOwner ^{:name "a"} amo-a {:owns [amo-x]})
(LOwner ^{:name "b"} amo-b {:owns [amo-x]})

(LOwned ^{:name "y"} amo-y)
(LOwner ^{:name "c"} amo-c {:owns [amo-y]})

(deftest at-most-one-fires-on-a-second-incoming
  (is (contains? (laws (build/vars->cozo [#'amo-x #'amo-a #'amo-b])) "at most one owner"))
  (is (not (contains? (laws (build/vars->cozo [#'amo-y #'amo-c])) "at most one owner"))))

;; ── qualified :when / exempting :unless (datalog + scalar-map) ────────────────

(defstructure LGate
  "has with a DATALOG :when (a relation-presence qualifier) AND a DATALOG :unless — an
   instance targeted by a :holds edge, unless it is skipped, must carry :names."
  {:skip  [:? :boolean]
   :names [:? LDoc]}
  (law "a held, non-skipped gate names a target"
    (has :names
         :when   [[?hr :rel/kind :holds] [?hr :rel/to ?x]]
         :unless [[?x :val/skip true]])
    {:key :held-gate}))
(defstructure LHolder "holds gates" {:holds [:* LGate]})

(LGate ^{:name "unheld"} qg-unheld)                        ; no :holds edge → :when excludes it
(LGate ^{:name "held-bare"} qg-held-bare)
(LHolder ^{:name "h1"} qg-h1 {:holds [qg-held-bare]})      ; held, no :names → offends
(LDoc  ^{:name "gt"} qg-target)
(LGate ^{:name "held-named"} qg-held-named {:names qg-target})
(LHolder ^{:name "h2"} qg-h2 {:holds [qg-held-named]})     ; held, has :names → fine
(LGate ^{:name "held-skip"} qg-held-skip {:skip true})
(LHolder ^{:name "h3"} qg-h3 {:holds [qg-held-skip]})      ; held, no :names, skipped → exempt

(deftest has-with-datalog-when-and-unless
  (testing "a datalog :when qualifies subjects by a relation clause; a datalog :unless exempts them"
    (is (contains? (laws (build/vars->cozo [#'qg-held-bare #'qg-h1]))
                   "a held, non-skipped gate names a target"))
    (is (not (contains? (laws (build/vars->cozo [#'qg-unheld]))
                        "a held, non-skipped gate names a target")))
    (is (not (contains? (laws (build/vars->cozo [#'qg-held-named #'qg-h2 #'qg-target]))
                        "a held, non-skipped gate names a target")))
    (is (not (contains? (laws (build/vars->cozo [#'qg-held-skip #'qg-h3]))
                        "a held, non-skipped gate names a target")))))

(defstructure LMember
  "matched-by with a scalar-map :unless — every member must be held by a Group, except a
   synthetic one (exempt by :tag)."
  {:tag [:? :string]}
  (law "every member is grouped except the synthetic"
    (matched-by :holds-member :from LGroup :unless {:tag "synthetic"})
    {:key :laws-test/every-member-is-grouped-except-the}))
(defstructure LGroup "groups members" {:holds-member [:* LMember]})

(LMember ^{:name "loose"} em-loose)                        ; not held → offends
(LMember ^{:name "kept"} em-kept)
(LGroup  ^{:name "g"} em-g {:holds-member [em-kept]})      ; held → fine
(LMember ^{:name "synthetic"} em-synth {:tag "synthetic"}) ; not held but exempt

(deftest matched-by-with-scalar-unless
  (testing "a scalar-map :unless exempts matching subjects"
    (is (contains? (laws (build/vars->cozo [#'em-loose]))
                   "every member is grouped except the synthetic"))
    (is (not (contains? (laws (build/vars->cozo [#'em-kept #'em-g]))
                        "every member is grouped except the synthetic")))
    (is (not (contains? (laws (build/vars->cozo [#'em-synth]))
                        "every member is grouped except the synthetic")))))

(deftest combinator-key-rides-a-combinator-law
  (testing "a trailing :key on a combinator law flows into violations-of"
    (let [db (build/vars->cozo [#'qg-held-bare #'qg-h1])]
      (is (seq (law/violations-of db :held-gate))))))

(deftest unknown-law-key-throws
  (testing "a worklist reader addressing a key no registered law carries fails LOUD — a
            retired/misspelled key must not read as an empty (clean) worklist forever"
    (let [db (build/vars->cozo [#'qg-held-bare #'qg-h1])]
      (is (thrown-with-msg? clojure.lang.ExceptionInfo #"no law keyed :no-such-law"
            (law/violations-of db :no-such-law)))
      (is (thrown-with-msg? clojure.lang.ExceptionInfo #"no law keyed"
            (law/violation-names db :corresponds/Operation.retired-demand))))))

;; ── surface errors ────────────────────────────────────────────────────────────

(deftest unknown-combinator-is-rejected-at-expansion
  (let [msg (try (let [_ (macroexpand
                          '(fukan.canvas.core.structure/defstructure BadComb "d"
                             (law "nope" (frobnicate :x) {:key :laws-test/nope})))]
                   "no throw")
                 (catch Throwable e
                   (loop [t e] (if-let [c (ex-cause t)] (recur c) (ex-message t)))))]
    (is (re-find #"unknown law combinator" msg))))

(defn- expansion-error
  "The innermost message a `defstructure` form throws while expanding, or \"no throw\"."
  [form]
  (try (let [_ (macroexpand form)] "no throw")
       (catch Throwable e
         (loop [t e] (if-let [c (ex-cause t)] (recur c) (ex-message t))))))

(deftest a-law-without-a-key-is-refused-at-declaration
  (testing "a law is identified by its key, so one with none is refused naming the law"
    (is (re-find #"law \"keyless\" needs a keyword :key"
                 (expansion-error '(fukan.canvas.core.structure/defstructure KeylessMap "d"
                                     (law "keyless" {:offenders [?x] :where [[?x :val/a 1]]})))))
    (is (re-find #"law \"keyless\" needs a keyword :key"
                 (expansion-error '(fukan.canvas.core.structure/defstructure KeylessComb "d"
                                     (law "keyless" (has :r))))))
    (is (re-find #"law \"stringly\" needs a keyword :key"
                 (expansion-error '(fukan.canvas.core.structure/defstructure StringKey "d"
                                     (law "stringly" {:key "k" :offenders [?x] :where [[?x :val/a 1]]})))))))

(deftest a-law-key-names-one-law
  (let [law (fn [d k] {:desc d :key k :offenders '[?x] :where '[[?x :val/never true]]})]
    (testing "two laws of one structure sharing a key are refused, naming both"
      (is (thrown-with-msg? clojure.lang.ExceptionInfo
                            #"declares 2 laws keyed :laws-test/twice — .*\"one\", \"two\""
            (s/register-structure! {:tag ::TwiceKeyed :doc "d" :slots []
                                    :laws [(law "one" :laws-test/twice) (law "two" :laws-test/twice)]})))
      (is (nil? (s/structure-by-tag ::TwiceKeyed)) "and nothing is registered"))
    (testing "a key another structure's law holds is refused, naming the holder"
      (is (thrown-with-msg? clojure.lang.ExceptionInfo
                            #"is keyed :laws-test/every-flagged-doc-is-approved-by, which .*LDoc's law"
            (s/register-structure! {:tag ::Elsewhere :doc "d" :slots []
                                    :laws [(law "twin" (:key (first (:laws (s/structure-by-tag ::LDoc)))))]})))
      (is (nil? (s/structure-by-tag ::Elsewhere))))
    (testing "re-registering a structure (a REPL reload) keeps its own keys"
      (let [sdef (s/structure-by-tag ::LDoc)]
        (is (= ::LDoc (s/register-structure! sdef)))))))

(deftest combinator-laws-keep-their-authored-src
  (testing "the authored combinator form survives parsing (the print-dual renders it)"
    (let [law (first (:laws (s/structure-by-tag ::LDoc)))]
      (is (= '(matched-by :approves :from LReviewer :when {:flag true}) (:src law))))))

;; (The law :key + violations-of coverage rode the TrustBoundary `:totality` law, retired with the
;; principles layer. The `combinator-key-rides-a-combinator-law` test above exercises the same
;; keyed-law path over a live combinator law.)

;; ── correspondence coverage READINGS (the ex-`:corresponds/*` demand laws) ────
;; The essential `correspond` (2026-07-23) dissolved the generated carrier/coverage/relation-map demand
;; LAWS into READINGS over the ambient `corresponds`/`realized-*` rules. The tests below reuse the same
;; fixtures but assert the reading queries (the shape dev/user.clj's `drift`/`encapsulation`/`type-drift`
;; run) instead of the retired law keys. `law/check` gates parity separately (0 violations).

(defn- read-names
  "Run a datalog READING (auto-injecting the vocab rules) → the set of names bound to ?n."
  [db clauses]
  (set (cq/q (into '[:find [?n ...] :in $ % :where] clauses) db (s/vocab-rules))))

(deftest drift-reading-flags-an-unrealized-op-when-code-is-extracted
  (testing "the drift reading (ex-:corresponds/Operation.total): an authored op with no `corresponds`
            twin is unrealized iff any code is extracted (the `Fn` gate makes it vacuous otherwise)"
    (let [mk (fn [with-code?]
               (build/tx-maps->cozo
                (cond-> [{:db/id -1 :structure/of :fukan.common.vocab.code.module/Module :entity/id "m" :entity/name "m"}
                         {:db/id -2 :structure/of :fukan.common.vocab.code.operation/Operation :entity/name "lonely"}
                         {:rel/id "m|child|lonely" :rel/from -1 :rel/kind :child :rel/to -2}]
                  with-code? (conj {:db/id -3 :structure/of :fukan.common.extraction.clojure.operation/Fn
                                    :entity/name "other" :val/extracted true}))))
          drift (fn [db] (read-names db '[(is ?op :fukan.common.vocab.code.operation/Operation) (design ?op)
                                          (is ?_g :fukan.common.extraction.clojure.operation/Fn)
                                          (not-join [?op] (corresponds ?op ?_t))
                                          [?op :entity/name ?n]]))]
      (is (contains? (drift (mk true)) "lonely"))
      (is (empty? (drift (mk false)))
          "no code extracted → the drift reading is vacuous (the gate)"))))

;; ── op-level delegates realization (the roll-up public-call graph, :sub / preserve) ──
;; The FIDELITY (faithful) direction was retired 2026-07-20: it is an architectural concern enforced by
;; Subsystem `:may-depend` conformance, not op-by-op. delegates keeps only realization (⊑ preserve).

;; The COMMON BASE (raw tx-maps): design modules s,t with s-op→(delegates)→t-op, code modules
;; fukan.s/fukan.t with twins s-op/t-op. The five dbs derive from it by stated deltas.
(def ^:private container-base
  [{:db/id -1 :structure/of :fukan.common.vocab.code.module/Module :entity/name "s"}
   {:db/id -2 :structure/of :fukan.common.vocab.code.module/Module :entity/name "t"}
   {:db/id -3 :structure/of :fukan.common.vocab.code.operation/Operation :entity/name "s-op"}
   {:db/id -4 :structure/of :fukan.common.vocab.code.operation/Operation :entity/name "t-op"}
   {:rel/id "s|child|s-op" :rel/from -1 :rel/kind :child :rel/to -3}
   {:rel/id "t|child|t-op" :rel/from -2 :rel/kind :child :rel/to -4}
   {:rel/id "s-op|delegates|t-op" :rel/from -3 :rel/kind :delegates :rel/to -4}
   {:db/id -5 :structure/of :fukan.common.extraction.clojure.module/Ns :entity/name "fukan.s" :val/extracted true}
   {:db/id -6 :structure/of :fukan.common.extraction.clojure.module/Ns :entity/name "fukan.t" :val/extracted true}
   {:db/id -7 :structure/of :fukan.common.extraction.clojure.operation/Fn :entity/name "s-op" :val/extracted true}
   {:db/id -8 :structure/of :fukan.common.extraction.clojure.operation/Fn :entity/name "t-op" :val/extracted true}
   {:rel/id "ks|child|s" :rel/from -5 :rel/kind :child :rel/to -7}
   {:rel/id "kt|child|t" :rel/from -6 :rel/kind :child :rel/to -8}])

;; no-call-db: base as-is (delegation, twins, NO :calls edge → realized offender s-op)
(def ^:private no-call-db (build/tx-maps->cozo container-base))

;; with-call-db: base + :calls edge between code twins → realized green
(def ^:private with-call-db
  (build/tx-maps->cozo (conj container-base {:rel/id "call" :rel/from -7 :rel/kind :calls :rel/to -8})))

;; untwinned-module-db: base MINUS -5/-7 and their rels (module s has NO twin;
;; keep -6/-8 so a root-kind fact exists → realized offender s-op)
(def ^:private untwinned-module-db
  (build/tx-maps->cozo
   (filterv #(and (not= -5 (:db/id %))
                  (not= -7 (:db/id %))
                  (not= "ks|child|s" (:rel/id %)))
            container-base)))

;; the delegates-realization reading: a design delegation whose endpoints BOTH pair (corresponds) but
;; whose twins don't reach each other along the public-call path (`realized-delegates`). An endpoint
;; with no twin is out of scope (the `corresponds` guards drop it) — its existence is drift's concern.
(defn- delegate-drift [db]
  (read-names db '[(delegates ?a ?b)
                   (corresponds ?a ?_fa) (corresponds ?b ?_fb)
                   (not-join [?a ?b] (realized-delegates ?a ?b))
                   [?a :entity/name ?n]]))

(deftest delegates-realized-fires-without-a-backing-call
  (testing "op-level reading: a cross-module design delegation whose endpoint twins never reach each
            other through the fact call graph is an offender; adding the :calls edge clears it"
    (is (= #{"s-op"} (delegate-drift no-call-db)))
    (is (empty? (delegate-drift with-call-db)))))

(deftest delegates-realized-ignores-a-delegation-whose-endpoint-has-no-twin
  (testing "op-altitude reading: a design endpoint with NO extracted twin is OUT OF SCOPE for
            realization — the `corresponds` guard drops it; its existence is drift's concern, not this"
    (is (empty? (delegate-drift untwinned-module-db)))))


;; ── performs reflect (⊒) — the path relation map (ex-EffectCorrespondence) ──────────

;; The COMMON BASE (raw tx-maps): one shared io Effect node (-10), design module m (-1),
;; authored op f (-2) exposed by m; extracted module fukan.m (-3), extracted twin f (-4)
;; calls extracted g (-5), g performs io (-10). Both strata share the SAME Effect node
;; (content-deduped ^:value) — identity semantics.
(def ^:private effect-base
  [{:db/id -10 :structure/of :fukan.common.vocab.code.effect/Effect :val/name "io"}
   {:db/id -1 :structure/of :fukan.common.vocab.code.module/Module :entity/name "m"}
   {:db/id -2 :structure/of :fukan.common.vocab.code.operation/Operation :entity/name "f"}
   {:rel/id "m|child|f" :rel/from -1 :rel/kind :child :rel/to -2}
   {:db/id -3 :structure/of :fukan.common.extraction.clojure.module/Ns :entity/name "fukan.m" :val/extracted true}
   {:db/id -4 :structure/of :fukan.common.extraction.clojure.operation/Fn :entity/name "f" :val/extracted true}
   {:db/id -5 :structure/of :fukan.common.extraction.clojure.operation/Fn :entity/name "g" :val/extracted true}
   {:rel/id "km|child|f" :rel/from -3 :rel/kind :child :rel/to -4}
   {:rel/id "km|child|g" :rel/from -3 :rel/kind :child :rel/to -5}
   {:rel/id "f|calls|g"  :rel/from -4 :rel/kind :calls :rel/to -5}
   {:rel/id "g|performs|io" :rel/from -5 :rel/kind :performs :rel/to -10}])
;; undeclared-db = effect-base (twin reaches io via g; design f declares nothing → offender f)
;; declared-db   = base + authored f performs same io value node → green (identity semantics)
(def ^:private undeclared-db  (build/tx-maps->cozo effect-base))
(def ^:private declared-db
  (build/tx-maps->cozo (conj effect-base {:rel/id "af|performs|io" :rel/from -2 :rel/kind :performs :rel/to -10})))

;; direct-effect-db: fresh minimal pair — design op "d" exposed by "m2", extracted twin "d"
;; performs io DIRECTLY (no call hops), no design :performs → offender d (the reflexive base)
(def ^:private direct-effect-db
  (build/tx-maps->cozo
   [{:db/id -10 :structure/of :fukan.common.vocab.code.effect/Effect :val/name "io"}
    {:db/id -1 :structure/of :fukan.common.vocab.code.module/Module :entity/name "m2"}
    {:db/id -2 :structure/of :fukan.common.vocab.code.operation/Operation :entity/name "d"}
    {:rel/id "m2|child|d" :rel/from -1 :rel/kind :child :rel/to -2}
    {:db/id -3 :structure/of :fukan.common.extraction.clojure.module/Ns :entity/name "fukan.m2" :val/extracted true}
    {:db/id -4 :structure/of :fukan.common.extraction.clojure.operation/Fn :entity/name "d" :val/extracted true}
    {:rel/id "km2|child|d" :rel/from -3 :rel/kind :child :rel/to -4}
    {:rel/id "d|performs|io" :rel/from -4 :rel/kind :performs :rel/to -10}]))

;; the effect-coverage reading: a design op whose twin REACHES an effect (via `realized-performs`, the
;; `calls*·performs` roll-up) that the design op does NOT itself declare. Identity is by the shared
;; content-deduped Effect node (a `^:value`, its own `corresponds` witness).
(defn- effect-drift [db]
  (read-names db '[(realized-performs ?a ?e)
                   (not-join [?a ?e] (performs ?a ?e))
                   [?a :entity/name ?n]]))

(deftest performs-covered-fires-on-a-transitively-reached-undeclared-effect
  (testing "the twin reaches io via a call chain; the design op declares nothing → offender;
            declaring io (same value node) → green"
    (is (= #{"f"} (effect-drift undeclared-db)))
    (is (empty? (effect-drift declared-db)))))

(deftest performs-covered-includes-the-twin-s-DIRECT-effects
  (testing "the reflexive base: an effect the twin performs directly (zero call hops) must be declared"
    (is (= #{"d"} (effect-drift direct-effect-db)))))

;; (The `seam-keys-equal-generated-law-keys` unit test — asserting `s/correspondence`'s key index
;;  against `s/laws-of`'s generated `:corresponds/*` keys — was removed at the kernel demolition
;;  (Task 4): the legacy seam it compared is gone, and the essential `correspond` construct
;;  generates no `:corresponds/*` law keys to compare against.)

;; ── the out↦out FORWARD map subsumes coverage (ledgered dedicated offender test) ──

;; the type-drift reading (ex-:corresponds/Operation.agrees): a paired op and its twin whose `:in`/`:out`
;; type nodes disagree by eid, either direction. ⚠ set-equality (no `:rel/order`) — a pure reorder reads
;; as adhering; a missing/differing `:out` or a dropped `:in` arg is caught.
(defn- type-drift [db]
  (read-names db '[(is ?op :fukan.common.vocab.code.operation/Operation) (design ?op)
                   (corresponds ?op ?fn)
                   (or-join [?op ?fn]
                     (and (out ?op ?o) (not-join [?fn ?o] (out ?fn ?o)))
                     (and (out ?fn ?o) (not-join [?op ?o] (out ?op ?o)))
                     (and (in ?op ?s)  (not-join [?fn ?s] (in ?fn ?s)))
                     (and (in ?fn ?s)  (not-join [?op ?s] (in ?op ?s))))
                   [?op :entity/name ?n]]))

(deftest type-drift-reading-fires-on-a-twin-missing-a-modelled-out
  (testing "a public modelled op that DECLARES an :out whose twin declares NO :out disagrees (the
            folded-in type-coverage failure mode); a twin carrying the same :out node is green"
    (let [mk (fn [twin-datoms]
               (build/tx-maps->cozo
                (concat
                 [{:db/id -1 :structure/of :fukan.common.vocab.code.module/Module :entity/name "m"}
                  {:db/id -2 :structure/of :fukan.common.vocab.code.operation/Operation :entity/name "f"}
                  {:rel/id "m|child|f" :rel/from -1 :rel/kind :child :rel/to -2}
                  {:db/id -5 :structure/of :fukan.common.typing.malli/Schema :val/kind "nil"}  ; design f's modelled :out
                  {:rel/id "f|out|s5" :rel/from -2 :rel/kind :out :rel/to -5}
                  {:db/id -3 :structure/of :fukan.common.extraction.clojure.module/Ns :entity/name "fukan.m" :val/extracted true}
                  {:db/id -4 :structure/of :fukan.common.extraction.clojure.operation/Fn :entity/name "f" :val/extracted true}
                  {:rel/id "km|child|f" :rel/from -3 :rel/kind :child :rel/to -4}]
                 twin-datoms)))
          no-sig   (mk [])                                                    ; twin declares no :out → disagree
          with-sig (mk [{:rel/id "tf|out" :rel/from -4 :rel/kind :out :rel/to -5}])] ; twin :out = the SAME node → green
      (is (= #{"f"} (type-drift no-sig))
          "design declares an :out, twin declares none → out↦out disagreement")
      (is (empty? (type-drift with-sig))
          "the same twin carrying the modelled :out → green"))))

;; ── the relation-map primitive (rel incl E): expression lowering + law generation ──

(deftest relation-map-expression-lowering
  (testing "`E` (regular relations, the ONE path language) lowers to step lists the clause compiler walks"
    (is (= '[[calls :one]]                       (#'s/path-steps :calls))      "an atom is a one-hop step")
    (is (= '[[calls :one+]]                      (#'s/path-steps [:+ :calls])) ":+ → the closure step")
    (is (= '[[calls :zero+]]                     (#'s/path-steps [:* :calls])) ":* → the zero-or-more step")
    (is (= '[[calls :zero-one]]                  (#'s/path-steps [:? :calls])) ":? → the zero-or-one step")
    (is (= '[[calls :zero+] [performs :one]]     (#'s/path-steps [:cat [:* :calls] :performs])) ":cat concatenates steps")
    (is (= '[[:alt [:via :realized-by]]]         (#'s/path-steps [:alt :via :realized-by])) ":alt is a branch step"))
  (testing "the whole regex AST lowers inline now — :alt to an or-join whose branches bind positively"
    (is (true? (#'s/path-lowerable? [:alt :a [:cat :b :c]])))
    (is (true? (#'s/path-lowerable? [:? :a])))
    (let [[clause] (s/expand-clauses '[(path ?x [:alt :a :b] ?y)])]
      (is (= 'or-join (first clause)) "an :alt path is one or-join clause")
      (is (= '[?x ?y] (second clause)) "both endpoints escape via the join vars")))
  (testing "the fragment's edge: compound closure and zero-admitting :alt branches still refuse inline"
    (is (thrown? Exception (#'s/path-steps [:* [:cat :a :b]])) "closure over a compound — name a defrelation")
    (is (false? (#'s/path-lowerable? [:alt :a [:* :b]])) "a zero-admitting branch admits the empty path")
    (is (thrown? Exception (s/expand-clauses '[(path ?x [:alt :a [:* :b]] ?y)])))
    (is (thrown-with-msg? Exception #"suffix segments .* retired"
                          (s/expand-clauses '[(path ?x [:calls* :performs] ?y)]))
        "the old suffix-segment vector errors loudly, naming the migration")))

;; (The `relation-map-generates-directional-laws` unit test — asserting `#'s/relation-map-laws`'s
;;  `(twin ?a ?ea)` law shapes — was removed at the essential-correspond cutover: it pinned the legacy
;;  relation-map/node-demand law generator, which Task 4 demolishes. The general E-language lowering it
;;  shared with the new construct is still covered by `relation-map-expression-lowering` above.)

;; ── (is ?v Sort): declaration-site sort resolution + compiler lowering ─────────

(defstructure IsThing "is-fixture: a direct sort." {:t [:? :string]})
(defstructure IsOn "is-fixture: derived — an IsThing whose t is \"on\"."
  (eq [(is ?e IsThing) [?e :val/t "on"]]))
(defstructure IsAudit
  "is-fixture: a global law over the ns-precise sort — every IsThing carries t."
  (law "every IsThing has t"
    {:key :laws-test/every-isthing-has-t
     :scope :global
     :offenders [?x]
     :where [(is ?x IsThing) (not-join [?x] [?x :val/t ?v])]}))
(defstructure IsSelf
  "is-fixture: a SELF-reference — the law names the structure being defined."
  {:next [:? IsSelf]}
  (law "no self-next"
    {:key :laws-test/no-self-next
     :offenders [?x]
     :where [(is ?x IsSelf) [?r :rel/from ?x] [?r :rel/kind :next] [?r :rel/to ?x]]}))
(s/defrelation :is-genus "is-fixture: a bare relation element — NOT a sort")

(IsThing is-on  {:t "on"})
(IsThing is-bare)
(declare is-loop)
(IsSelf is-loop {:next is-loop})

(deftest is-resolves-at-declaration-time
  (testing "the stored law carries the resolved qualified tag, not the symbol"
    (let [audit (first (filter #(= "every IsThing has t" (:desc %))
                               (s/laws-of (s/structure-by-tag ::IsAudit))))]
      (is (= '(is ?x :fukan.canvas.core.laws-test/IsThing) (first (:where audit))))))
  (testing "a derived sort's rule body resolves too"
    (is (= '(is ?e :fukan.canvas.core.laws-test/IsThing)
           (first (:eq (s/structure-by-tag ::IsOn))))))
  (testing "the defining structure's own name resolves before its registration (self-tag)"
    (let [self (first (filter #(= "no self-next" (:desc %))
                              (s/laws-of (s/structure-by-tag ::IsSelf))))]
      (is (= '(is ?x :fukan.canvas.core.laws-test/IsSelf) (first (:where self)))))))

(deftest is-lowers-and-fires
  (let [db (build/vars->cozo [#'is-on #'is-bare #'is-loop])]
    (testing "a direct tag lowers to the :structure/of triple — the law fires on the t-less IsThing"
      (is (= 1 (count (->> (law/check db)
                           (filter #(= "every IsThing has t" (:law %)))
                           (mapcat :offenders))))))
    (testing "the self-referential law fires on the self-loop"
      (is (seq (->> (law/check db) (filter #(= "no self-next" (:law %)))))))
    (testing "(is ?n <tag>) works in an evaluated context — the compiler lowers the tag form"
      (is (= 2 (count (cq/q '[:find ?n :in $ % :where (is ?n ::IsThing)]
                            db (s/vocab-rules))))))
    (testing "a derived sort lowers to its kind-rule call"
      (is (= 1 (count (cq/q '[:find ?n :in $ % :where (is ?n ::IsOn)]
                            db (s/vocab-rules))))))))

(deftest is-surface-errors
  (testing "an unresolvable sort symbol throws at declaration, naming the sort"
    (let [msg (try (let [_ (macroexpand
                            '(fukan.canvas.core.structure/defstructure IsBad "d"
                               (law "nope" {:key :laws-test/nope :offenders [?x] :where [(is ?x NoSuchSort)]})))]
                     "no throw")
                   (catch Throwable e
                     (loop [t e] (if-let [c (ex-cause t)] (recur c) (ex-message t)))))]
      (is (re-find #"no structure named NoSuchSort" msg))))
  (testing "a bare sort symbol in an evaluated context throws — no resolution context"
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"resolves only in a declaration"
          (cq/q '[:find ?n :where (is ?n IsThing)] (build/vars->cozo [#'is-on])))))
  (testing "a relation element is rejected — (is …) takes a sort"
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"relation element, not a sort"
          (cq/q '[:find ?a :where (is ?a :is-genus)] (build/vars->cozo [#'is-on]))))))
