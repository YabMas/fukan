(ns fukan.cozo.law-test
  "The Cozo law engine (datalog→CozoScript compiler) — first family: slot-cardinality
   laws (datom / not / not-join / not=). Unit-tests the compiled CozoScript, and that the
   compiled law family finds no false positives on the real (green) model. (Cozo-standalone —
   the datascript oracle this once carried retired with the dep; the broader cozo law
   coverage now lives in the correspondence / subsystem / laws tests.)"
  (:require [clojure.test :refer [deftest is testing]]
            ;; composition root — registers the fact extractor for build-model "src"
            [fukan.infra.model]
            [fukan.model.pipeline :as pipeline]
            [fukan.cozo.db :as db]
            [fukan.cozo.mirror :as mirror]
            [fukan.canvas.core.structure :refer [defstructure]]
            [fukan.cozo.law :as law]
            [fukan.cozo.query :as query]))

(deftest compiles-a-not-join-cardinality-law
  (testing "compile-law emits the expected CozoScript for a none (not-join) law"
    ;; the not-join helper is named by content hash (pure compiler) — `nj_hsighp` is the
    ;; deterministic name for this clause, stable across runs
    ;; every clause is DIRECT stored-relation access — never a view (a view is materialized and a
    ;; materialized relation has no key, which cost ~136x on any multi-hop join). The bucket comes
    ;; from the substrate's fixed encoding, so this compiles the same with no db in hand.
    (is (= (str "nj_hsighp[x] := *t_int[r, 'rel/from', x], *t_str[r, 'rel/kind', 'exposes']\n"
                "?[x] := *t_str[x, 'structure/of', 'fukan.common.vocab.code.module/Module'], not nj_hsighp[x]")
           (law/compile-law '{:offenders [?x]
                              :where [[?x :structure/of :fukan.common.vocab.code.module/Module]
                                      (not-join [?x] [?r :rel/from ?x] [?r :rel/kind :exposes])]}
                            {})))))

(deftest compiles-a-not=-cardinality-law
  (testing "compile-law emits the expected CozoScript for an at-most-one (not=) law"
    (is (= (str "?[x] := *t_str[x, 'structure/of', 'M/K'], *t_int[r1, 'rel/from', x], "
                "*t_str[r1, 'rel/kind', 'shape'], *t_int[r2, 'rel/from', x], "
                "*t_str[r2, 'rel/kind', 'shape'], r1 != r2")
           (law/compile-law '{:offenders [?x]
                              :where [[?x :structure/of :M/K]
                                      [?r1 :rel/from ?x] [?r1 :rel/kind :shape]
                                      [?r2 :rel/from ?x] [?r2 :rel/kind :shape]
                                      [(not= ?r1 ?r2)]]}
                            {})))))

(deftest compiled-laws-find-no-false-positives-on-the-real-model
  (testing "the compiler supports a family of laws, and they find no offenders on the green model"
    ;; every source root: the layers the self-model declares cover the whole repository
    (let [cdb (pipeline/build-model ["src" "common" "fabric" "resource/src" "lexicon/src" "lexicon/verdict/src"])]
      (try
        (let [results  (law/check-structural cdb)
              compiled (remove :unsupported results)
              fired    (filter :offenders compiled)]
          (is (seq compiled) "precondition: the compiler supports the slot-cardinality law family")
          (is (empty? fired) "no compiled law false-positives on the green real model"))
        (finally (db/close cdb))))))

(deftest check-fails-closed-when-any-law-is-unsupported
  (testing "an unevaluated law can never disappear into a false-green satisfaction result"
    (with-redefs [law/check-structural
                  (fn [_]
                    [{:structure :x/T :law "supported"}
                     {:structure :x/T :law "not compiled" :unsupported true}])]
      (try
        (law/check ::db)
        (is false "check must throw when satisfaction is undecidable")
        (catch clojure.lang.ExceptionInfo e
          (is (re-find #"cannot decide model satisfaction" (ex-message e)))
          (is (= [{:structure :x/T :law "not compiled" :unsupported true}]
                 (:unsupported (ex-data e)))))))))

(deftest a-violation-carries-the-law-s-offender-var-names
  (testing "a multi-var law's row is four names in a line unless something says which column is
            which. `:vars` travels with the rows so a consumer — a CLI, an agent harness — can
            label them, which is the difference between a finding that is readable downstream
            and one that has to be correlated back against the law by hand."
    (let [cdb (pipeline/build-model "src")]
      (try
        (let [results (remove :unsupported (law/check-structural cdb))]
          (is (seq results) "precondition: some law compiled")
          (is (every? #(vector? (:vars %)) results))
          (is (every? #(every? symbol? (:vars %)) results)
              "the law's own var symbols, not a rendering of them"))
        (finally (db/close cdb))))))

(deftest a-hyphenated-offender-var-still-compiles
  (testing "a datalog var is an ordinary Clojure symbol, and `?from-band` is how one is
            naturally spelled. Unmunged it lowers to the invalid CozoScript identifier
            `from-band` and the law fails closed as UNDECIDABLE — which is honest, and still
            the wrong answer. Offender var names travel to consumers now, so they are chosen
            to read."
    (is (= (str "?[from_band, to_band] := *t_str[from_band, 'structure/of', 'M/K'], "
                "*t_int[r, 'rel/from', from_band], *t_int[r, 'rel/to', to_band]")
           (law/compile-law '{:offenders [?from-band ?to-band]
                              :where [[?from-band :structure/of :M/K]
                                      [?r :rel/from ?from-band]
                                      [?r :rel/to ?to-band]]}
                            {})))))

;; ── the per-law budget ────────────────────────────────────────────────────────

(deftest a-law-that-outruns-its-budget-is-abandoned-not-waited-on
  (testing "`bounded` gives one law a wall-clock and stops paying when it passes. Without a bound,
            one pathological law is indistinguishable from a slow project."
    (binding [law/*law-budget-ms* 50]
      (is (= :fukan.cozo.law/over-budget
             (#'law/bounded (fn [] (Thread/sleep 10000) :finished)))))))

(deftest a-law-within-its-budget-answers-normally
  (binding [law/*law-budget-ms* 5000]
    (is (= :finished (#'law/bounded (fn [] :finished))))))

(deftest a-law-s-own-throw-reaches-the-caller
  (testing "the budget must not swallow the failure it was not there to catch — an uncompilable
            or unevaluable law still has to reach the `:unsupported` path"
    (binding [law/*law-budget-ms* 5000]
      (is (thrown-with-msg? clojure.lang.ExceptionInfo #"from the law"
                            (#'law/bounded (fn [] (throw (ex-info "from the law" {})))))))))

(deftest a-nil-budget-removes-the-bound
  (binding [law/*law-budget-ms* nil]
    (is (= :finished (#'law/bounded (fn [] :finished))))))

(deftest check-fails-closed-on-a-law-that-outran-its-budget
  (testing "an unevaluated sentence is neither satisfied nor refuted, and a law that outran its
            budget is unevaluated in exactly that sense — so it lands where an uncompilable law
            lands, and the report names it. Rendering it as a VIOLATION would be the checker
            reporting its own failure as a failure of the design."
    (with-redefs [law/check-structural
                  (fn [_] [{:structure :x/T :law "fast"}
                           {:structure :x/T :law "the slow one" :over-budget true}])]
      (try
        (law/check ::db)
        (is false "check must throw when a law could not be evaluated in time")
        (catch clojure.lang.ExceptionInfo e
          (is (re-find #"per-law budget" (ex-message e)))
          (is (= ["the slow one"] (mapv :law (:unsupported (ex-data e))))
              "the offending law names itself, which is the whole point of the bound"))))))

;; ── the memo on `check-structural` ───────────────────────────────────────────
;; Every law runs on every call and a consumer has no way to see that: brian's design check spent
;; half of its 105 seconds re-deciding a model it had already decided, because its report counted
;; three laws and called `check` once per count. The memo costs nothing to be right about and the
;; tests below are about the ways it could be WRONG, because a stale hit here is a false green —
;; the one output this project treats as worse than being slow.

(defstructure MemoThing
  "Fixture: one law that fires for a node carrying the flag."
  {:flagged [:? :boolean]}
  (law "nothing is flagged"
    {:key :law-test/nothing-is-flagged :offenders [?x] :where [(is ?x ::MemoThing) [?x :val/flagged true]]}))

(defn- memo-db
  "A db holding one unflagged MemoThing — green, and writable in place."
  []
  (mirror/load-datoms [[1 :structure/of ::MemoThing] [1 :entity/name "memo-thing"]]))

(deftest a-second-check-of-an-unchanged-model-is-the-first-answer
  (testing "the same vector object comes back — the evaluation happened once"
    (let [cdb (memo-db)]
      (try (is (identical? (law/check-structural cdb) (law/check-structural cdb)))
           (finally (db/close cdb))))))

(deftest two-models-checked-in-turn-keep-their-verdicts
  (testing "the verdicts live in the snapshot scope with room for a few models, so a process
            checking two in turn decides each once — a single slot traded one for the other"
    (let [a (memo-db) b (memo-db)]
      (try
        (let [ra (law/check-structural a) rb (law/check-structural b)]
          (is (identical? ra (law/check-structural a)))
          (is (identical? rb (law/check-structural b))))
        (finally (db/close a) (db/close b))))))

(deftest a-write-to-the-model-is-not-served-from-the-memo
  (testing "THE false-green test. `insert-datoms` writes in place and the db handle does not
            change, so a memo keyed on the handle alone would answer green about a model that has
            since acquired an offender. The write gives the db a new `db/snapshot-id`, which is
            what this key rides."
    (let [cdb (memo-db)]
      (try
        (is (empty? (filter :offenders (law/check-structural cdb))) "green before the write")
        (mirror/insert-datoms cdb [[2 :structure/of ::MemoThing] [2 :entity/name "flagged-thing"]
                                   [2 :fukan.cozo.law-test.MemoThing/flagged true]])
        (is (seq (filter :offenders (law/check-structural cdb)))
            "the offender the write introduced is reported, not cached away")
        (finally (db/close cdb))))))

(deftest a-check-records-each-laws-cost-and-a-memo-hit-says-so
  (testing "every law is listed with its outcome; the memo answers the second check, and the stats
            say it was a hit and carry the COLD cost the laws had when they were decided — a cached
            run must never read as a fast one"
    (let [cdb (memo-db)]
      (try
        (let [cold (:stats (db/with-stats #(law/check-structural cdb)))
              hit  (:stats (db/with-stats #(law/check-structural cdb)))
              memo (first (filter #(= "nothing is flagged" (:law %)) (:laws cold)))]
          (is (false? (:laws-cached? cold)))
          (is (true? (:laws-cached? hit)))
          (is (= :held (:outcome memo)))
          (is (nat-int? (:ms memo)))
          (is (= (:laws cold) (:laws hit)) "the hit reports the cold cost, unchanged"))
        (finally (db/close cdb))))))

(deftest the-budget-is-part-of-the-key
  (testing "a budget is part of the VERDICT, not of the question: the same laws over the same
            model decide or fail to decide depending on it, so a green answer must not be served
            to a caller asking under a budget that cannot reach it"
    (let [cdb (memo-db)]
      (try
        (is (empty? (law/check cdb)) "decided, under the default budget")
        (is (thrown? clojure.lang.ExceptionInfo
                     (binding [law/*law-budget-ms* 1] (law/check cdb)))
            "and undecidable under a budget of 1ms — the memo does not answer for it")
        (is (empty? (law/check cdb)) "and the real budget still decides afterwards")
        (finally (db/close cdb))))))

;; ── what the laws share is derived once ──────────────────────────────────────

(deftest the-relations-laws-share-are-held-once-and-change-no-verdict
  ;; 2026-12-13: every law is a program of its own and Cozo keeps nothing between programs, so a
  ;; relation five laws reach was derived five times — nido's module-dependency graph, 1.6 s each
  (let [cdb (pipeline/build-model "src")]
    (try
      (let [buckets   (#'query/buckets-of cdb)
            plan      (#'law/shared-plan buckets (#'law/all-laws))
            views     (binding [query/*attr-buckets* buckets]
                        (::query/inline (query/vocab-index)))
            rname     #'query/rname
            strip     (fn [rs] (set (map #(dissoc % :ms) rs)))]
        (is (seq plan) "fukan's own laws share relations")
        (is (not-any? #(contains? views (rname %)) plan) "and no view is among them")
        (is (= (strip (binding [query/*held* nil] (#'law/evaluate-laws cdb buckets (#'law/all-laws))))
               (strip (#'law/run-laws cdb buckets (#'law/all-laws))))
            "every law decides the same, held or not"))
      (finally (db/close cdb)))))
