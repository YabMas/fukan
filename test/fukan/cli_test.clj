(ns fukan.cli-test
  "The exit code is the CLI's whole answer to a program that never loaded the model, and its
   three values exist to separate a design that is VIOLATED from a checker that could not
   DECIDE. These pin that separation at the place it is easiest to lose — the render, which
   runs for the first time exactly when a check first goes red."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [fukan.canvas.core.structure :refer [defstructure]]
            [fukan.canvas.projection.instance :as inst]
            [fukan.cli :as cli]
            [fukan.cozo.build :as build]
            ;; also loaded for its side-effect: registering the Cozo check engine, so `law/check`
            ;; dispatches
            [fukan.cozo.law :as law]
            [fukan.cozo.query :as cq]
            [fukan.infra.model :as infra-model]
            [fukan.model.extraction :as extraction]
            [fukan.model.pipeline :as pipeline]
            [fukan.web.explorer :as explorer]))

(defstructure Card "Test fixture: a structure whose refined slot gives us a law that fires."
  {:card [:enum "one" "many"]})

(Card ^{:name "Bad"}  card-bad  {:card "lots"})
(Card ^{:name "Good"}  card-good  {:card "one"})
(Card ^{:name "Worse"} card-worse {:card "heaps"})

(defn- run-on
  "`run` over a canned model. `load-model` is the only thing stubbed — the check, the offender
   naming and the render are the real ones, which is the point: the render is what is on trial."
  [db args]
  (with-redefs [infra-model/load-model (fn [_] db)]
    (#'cli/run args)))

(deftest a-violated-model-is-unsatisfied
  (testing "a law fired: exit 1, with the offending form on stdout"
    (let [{:keys [code out]} (run-on (build/vars->cozo [#'card-bad]) ["check" "--format" "text"])]
      (is (= 1 code))
      (is (re-find #"Bad" out) "the offender is named, so 1 is a verdict a reader can act on"))))

(deftest a-clean-model-is-satisfied
  (testing "no law fired: exit 0"
    (is (= 0 (:code (run-on (build/vars->cozo [#'card-good]) ["check" "--format" "text"]))))))

(deftest a-render-that-throws-is-undecidable-not-unsatisfied
  (testing "the checker could not produce its report, so it exits 2 — reporting 1 would announce
            a violation nobody computed, with no offenders on stdout to show for it"
    (with-redefs [inst/violations-text (fn [& _] (throw (ex-info "render blew up" {})))]
      (let [{:keys [code error out]} (run-on (build/vars->cozo [#'card-bad])
                                             ["check" "--format" "text"])]
        (is (= 2 code))
        (is (= "render blew up" error))
        (is (re-find #":undecidable true" out))))))

(deftest an-edn-report-that-will-not-print-is-undecidable-too
  (testing "the same holds for the edn report — an offender whose form cannot be printed is a
            failure to decide, not a failure to conform"
    (let [db (build/vars->cozo [#'card-bad])]
      (with-redefs [cli/findings (fn [& _] {:ok false :violations [(reify Object
                                                                     (toString [_]
                                                                       (throw (ex-info "unprintable" {}))))]})]
        (is (= 2 (:code (run-on db ["check"]))))))))

;; ── which format pays for what ───────────────────────────────────────────────

(defn- counting-findings
  "`cli/findings` wrapped so a test can see whether the offender-naming pass ran at all. The
   original is captured OUTSIDE the redef — deref'ing the var inside would call the wrapper."
  [called]
  (let [orig cli/findings]
    (fn [& args] (swap! called inc) (apply orig args))))

(deftest text-format-does-not-pay-to-name-offenders
  (testing "`--format text` quotes each offender as its authored FORM and reads nothing `findings`
            computes. Running it anyway was a discarded pass — 111s of a 900-namespace project's
            run, naming 4,924 cells nobody printed."
    (let [called (atom 0)
          db     (build/vars->cozo [#'card-bad])]
      (with-redefs [cli/findings (counting-findings called)]
        (let [{:keys [code out]} (run-on db ["check" "--format" "text"])]
          (is (= 1 code) "precondition: the law still fires")
          (is (re-find #"Bad" out) "…and the offender is still on stdout, as its form")
          (is (zero? @called) "the text report never names the offenders"))))))

(deftest edn-format-does-pay-to-name-offenders
  (testing "the other half of the branch: `--format edn` IS the named-offender report, so it must
            still compute one"
    (let [called (atom 0)
          db     (build/vars->cozo [#'card-bad])]
      (with-redefs [cli/findings (counting-findings called)]
        (let [{:keys [code out]} (run-on db ["check"])]
          (is (= 1 code))
          (is (= 1 @called))
          (is (re-find #"Bad" out) "the eid is resolved to a name a consumer can act on"))))))

;; ── which flags a verb can consume ───────────────────────────────────────────

(deftest a-flag-a-verb-does-not-take-is-refused
  (testing "`describe --src` was accepted and ignored, which reads as a declaration checked against
            that source root. A declaration is what the project SAID and describe never opens the
            code, so the flag has no reader and the invocation is refused."
    (let [{:keys [code error]} (#'cli/run ["describe" "--src" "somewhere"])]
      (is (= 2 code))
      (is (= "`--src` is not a flag `describe` takes" error)
          "and the message names the flag in the form the caller typed it"))))

(deftest a-scoped-verdict-is-refused-whatever-the-selection-reads-as
  (testing "the refusal turns on the flag being PRESENT, not on its value. `--select nil` is a
            request to scope, and keying off truthiness handed it a whole-model verdict — the
            belief the three exit codes exist to prevent."
    (doseq [v ["nil" "[(Module ?n)]"]]
      (let [{:keys [code error]} (#'cli/run ["check" "--select" v])]
        (is (= 2 code) (str "check --select " v))
        (is (= "`--select` is not a flag `check` takes" error))))))

(deftest a-selection-that-reads-as-nothing-is-refused-not-widened
  (testing "`--select` with no value, or one reading as nil, asked to narrow: answering the whole
            design for it is the widening the refusals exist to prevent"
    (doseq [args [["describe" "--select"] ["describe" "--select" "nil"] ["report" "--select"]]]
      (let [{:keys [code error]} (#'cli/run args)]
        (is (= 2 code) (pr-str args))
        (is (= "`--select` needs a selection" error) (pr-str args))))))

(deftest a-format-refuses-what-its-answer-cannot-consume
  (testing "the index describes the WHOLE design however narrow the question that follows, so a
            selection it silently widened would be a promise it cannot keep"
    (let [{:keys [code error]} (#'cli/run ["describe" "--format" "index" "--select" "[(Module ?n)]"])]
      (is (= 2 code))
      (is (= "`--select` is not a flag `--format index` can consume" error)))))

(deftest an-unknown-verb-names-the-verbs-there-are
  (let [{:keys [code error]} (#'cli/run ["frobnicate"])]
    (is (= 2 code))
    (is (re-find #"`check` or `describe`" error))))

(deftest a-flag-a-verb-does-take-still-reaches-the-verb
  (testing "the table refuses; it does not narrow what a legal invocation gets. A check with the
            flags check reads still decides the whole model."
    (let [db (build/vars->cozo [#'card-bad])]
      (is (= 1 (:code (run-on db ["check" "--src" "src" "--format" "text"])))))))

;; ── view answers one view with no server; selection states the language ──────

(deftest view-answers-by-the-explorers-own-answer-and-opens-no-port
  (testing "the flags reach the explorer's answer as a graph request's parameters, unread, and the
            answer is the one a running explorer gives for the address printed"
    (let [asked  (atom nil)
          answer explorer/answer
          out    (java.io.File/createTempFile "fukan-view" ".png")
          args   ["view" "--nest" "child" "--link" "may-depend" "--select" "[(or-join [?n] (Subsystem ?n) (Module ?n))]"
                  "--open" "[[\"canvas.architecture.subsystems/web\"]]"
                  "--explorer" "http://example.test/x/" "--out" (str out)]
          {:keys [code out error] :as ran}
          (with-redefs [explorer/answer (fn [model params] (reset! asked params) (answer model params))
                        explorer/start  (fn [& _] (throw (ex-info "view started a server" {})))]
            (#'cli/run args))
          {:keys [address graph image]} (edn/read-string out)]
      (is (= 0 code) error)
      (is (nil? (:serving ran)))
      (is (= {"nest" "child" "link" "may-depend" "select" "[(or-join [?n] (Subsystem ?n) (Module ?n))]"
              "open" "[[\"canvas.architecture.subsystems/web\"]]"}
             @asked)
          "every flag as it was typed, and nothing the caller did not pass")
      (is (some #(= ["canvas.architecture.subsystems/web" "canvas.architecture.web.explorer/explorer"] (:path %))
                (:nodes graph))
          "the opened path is open")
      (is (= (str "http://example.test/x/?" (explorer/address @asked)) address))
      (testing "the image is the drawing, at the size reported"
        (let [png (javax.imageio.ImageIO/read (java.io.File. ^String (:png image)))]
          (is (= [(:width image) (:height image)] [(.getWidth png) (.getHeight png)])))
        (is (re-find #"^<svg " (slurp (:svg image))))
        (is (re-find #"\.svg$" (:svg image))))
      (.delete (java.io.File. ^String (:png image)))
      (.delete (java.io.File. ^String (:svg image))))))

(deftest view-address-merges-the-view-into-the-explorers-own-query
  (testing "a base already carrying a query keeps it, joined by `&`, and the transport reads the
            view back as the parameters answered"
    (let [{:keys [out]} (#'cli/run ["view" "--nest" "child" "--explorer" "http://localhost:7410/?theme=dark#top"])
          address (:address (edn/read-string out))
          [_ query] (re-matches #"[^?]*\?([^#]*)#top" address)]
      (is (some? query) address)
      (is (= {"theme" "dark" "nest" "child"}
             (#'explorer/query-params {:query-string query})))))
  (testing "a view parameter the base already names is replaced by the one answered, not repeated"
    (let [{:keys [out]} (#'cli/run ["view" "--nest" "child" "--explorer" "http://localhost:7410/?nest=link&root=x"])]
      (is (= "http://localhost:7410/?nest=child" (:address (edn/read-string out)))))))

(deftest the-image-view-writes-is-the-drawing-its-address-is-answered-with
  (testing "one drawing: the SVG beside `--out` is byte for byte the SVG a running explorer answers
            the printed address with, and a rooted view's address carries the root as one id"
    (let [held   (atom nil)
          answer explorer/answer
          web    "canvas.architecture.subsystems/web"
          file   (java.io.File/createTempFile "fukan-view" ".png")
          {:keys [code out error]}
          (with-redefs [explorer/answer (fn [model params] (reset! held model) (answer model params))]
            (#'cli/run ["view" "--nest" "child" "--link" "may-depend" "--root" web
                        "--explorer" "http://example.test/" "--out" (str file)]))
          {:keys [address graph image]} (edn/read-string out)
          query  (second (re-matches #"[^?]*\?(.*)" address))
          asked  (#'explorer/query-params {:query-string query})]
      (is (= 0 code) error)
      (is (= web (get asked "root")) "the root is the id itself, as the page's address keeps it")
      (is (seq (:nodes graph)))
      (is (= [:drawing (:svg (second (:answer (explorer/drawing @held asked))))]
             [:drawing (slurp (:svg image))]))
      (.delete (java.io.File. ^String (:png image)))
      (.delete (java.io.File. ^String (:svg image))))))

(deftest view-refuses-an-out-path-its-svg-would-overwrite
  (doseq [ext [".svg" ".SVG"]]
    (let [f (java.io.File/createTempFile "fukan-view" ext)
          _ (.delete f)
          {:keys [code error]} (#'cli/run ["view" "--nest" "child" "--out" (str f)])]
      (is (= 2 code))
      (is (re-find #"same file" (str error)))
      (is (not (.exists f)) "nothing is written"))))

(deftest view-writes-no-image-it-was-not-asked-for
  (let [{:keys [code out]} (#'cli/run ["view" "--nest" "child"])]
    (is (= 0 code))
    (is (= #{:address :graph} (set (keys (edn/read-string out)))))))

(deftest a-view-the-explorer-refuses-is-undecidable-with-its-reason
  (testing "a relation the model does not offer"
    (let [{:keys [code error]} (#'cli/run ["view" "--nest" "chld"])]
      (is (= 2 code))
      (is (re-find #"rejected.*chld" error))))
  (testing "a selection the engine refuses, in a sentence about the clause"
    (let [{:keys [code error]} (#'cli/run ["view" "--nest" "child" "--select" "[(or (Subsystem ?n) (Module ?n))]"])]
      (is (= 2 code))
      (is (re-find #"unanswerable.*\(or \(Subsystem \?n\) \(Module \?n\)\).*or-join" error))
      (is (not (re-find #"\u001b" error)))))
  (testing "a view flag given with no value reaches the explorer's parse and is refused there,
            never dropped into an answer the caller did not ask for"
    (doseq [flag ["--select" "--open" "--root" "--unplaced"]]
      (let [{:keys [code error]} (#'cli/run ["view" "--nest" "child" flag])]
        (is (= 2 code) flag)
        (is (re-find (re-pattern (str "rejected: " (subs flag 2))) (str error)) flag))))
  (testing "a flag of the verb's own given with no value is refused, not defaulted"
    (doseq [flag ["--out" "--explorer"]]
      (let [{:keys [code error]} (#'cli/run ["view" "--nest" "child" flag])]
        (is (= 2 code) flag)
        (is (re-find (re-pattern (str "`" flag "` needs a value")) (str error)) flag))))
  (testing "a flag in a value's place is a flag, not the value: the option before it was given
            none, and the flag itself is still given"
    (let [{:keys [code error]} (#'cli/run ["view" "--nest" "child" "--root" "--unplaced" "1"])]
      (is (= 2 code))
      (is (re-find #"rejected: root" (str error))))
    (let [{:keys [code error]} (#'cli/run ["view" "--nest" "child" "--out" "--root" "x"])]
      (is (= 2 code))
      (is (= "`--out` needs a value" error)))
    (let [{:keys [code error]} (#'cli/run ["describe" "--spec-dirs" "--format" "edn"])]
      (is (= 2 code))
      (is (= "`--spec-dirs` needs a value" error))))
  (testing "a view reads no code"
    (is (= "`--src` is not a flag `view` takes" (:error (#'cli/run ["view" "--nest" "child" "--src" "src"]))))))

(deftest selection-prints-the-reference-for-the-declared-design
  (let [{:keys [code out]} (#'cli/run ["selection"])]
    (is (= 0 code))
    (is (re-find #"## Worked selections" out))
    (is (re-find #"(?m)^    \[\(Operation \?n\)\]  ; \d+ nodes$" out)
        "built from this project's own sorts, with what it selected")))

;; ── explore serves, and says where on the one line it prints ──────────────────

(deftest explore-serves-the-declared-design-and-prints-where
  (testing "the printed line is the caller's readiness signal and the only way to learn a port it
            left to the OS, so it must name the port actually listened on"
    (let [db (build/vars->cozo [#'card-good])
          {:keys [code out serving]} (with-redefs [pipeline/build-model (fn [_] db)]
                                       (#'cli/run ["explore" "--port" "0"]))]
      (try
        (is (= 0 code))
        (is (some? serving) "run hands back the server, so -main knows not to exit under it")
        (let [[_ port] (re-matches #"fukan explorer: http://localhost:(\d+)/\n" out)]
          (is (= (str (explorer/port serving)) port))
          (is (re-find #"\"choices\"" (slurp (str "http://localhost:" port "/api/views")))))
        (finally (when serving (explorer/stop serving)))))))

(deftest explore-reads-no-code
  (testing "the explorer serves the declaration; a code root would be a flag with no reader"
    (let [{:keys [code error]} (#'cli/run ["explore" "--src" "src"])]
      (is (= 2 code))
      (is (= "`--src` is not a flag `explore` takes" error)))))

(deftest view-and-explore-read-the-code-only-when-asked-for-a-plane
  (testing "with no --plane the model is the declaration alone; with one, the producers read `src`,
            and a plane the model does not hold is the explorer's to refuse in `view`, and serves
            nothing in `explore`"
    (let [roots (atom [])
          built pipeline/build-model]
      ;; the producers' build is replaced by the declaration's, so what is asserted is the ROOT
      ;; asked for and what is done with a model that holds no plane — not fukan's own extraction
      (with-redefs [pipeline/build-model (fn [root] (swap! roots conj root) (built nil))
                    explorer/start       (fn [& _] (throw (ex-info "a server was started" {})))]
        (is (= 0 (:code (#'cli/run ["view" "--nest" "child"]))))
        (let [{:keys [code error]} (#'cli/run ["view" "--nest" "child" "--plane" "nowhere"])]
          (is (= 2 code))
          (is (re-find #"plane.*nowhere" error)))
        (let [{:keys [code error]} (#'cli/run ["explore" "--plane" "nowhere" "--port" "0"])]
          (is (= 2 code))
          (is (re-find #"no plane named \"nowhere\"" error)))
        ;; given with no value, `--plane` is present: it names no plane held, so nothing is served
        (doseq [args [["explore" "--plane"] ["explore" "--plane" "--port" "0"]]]
          (let [{:keys [code error]} (#'cli/run args)]
            (is (= 2 code) (pr-str args))
            (is (re-find #"`--plane` needs a value" (str error)) (pr-str args))))
        (is (= [nil "src" "src" "src" "src"] @roots))))))

(deftest a-port-that-is-not-a-number-is-refused-in-a-sentence
  (let [{:keys [code error]} (#'cli/run ["explore" "--port" "abc"])]
    (is (= 2 code))
    (is (= "`--port` takes a port number, not \"abc\"" error))))

;; ── the report is a function of the model, not of iteration order ────────────

(deftest an-unnameable-offender-is-named-by-a-key-that-survives-a-rebuild
  (testing "the label used to fall back to the eid, which the build that produced the db minted.
            Two builds of one model named the same node differently, so no report could be diffed
            against the previous run's."
    (let [db  (build/vars->cozo [#'card-bad])
          eid (ffirst (mapcat :offenders (law/check db)))]
      (is (some? eid) "precondition: the fixture law fired")
      (is (= "Bad" (law/offender-label db eid))
          "a named node still answers with its name")
      (is (some? (:entity/id (cq/entity db eid)))
          "and the key it would fall back to is one the assembler resolved it by, not the eid"))))

(deftest two-runs-over-one-model-print-the-same-bytes
  (testing "a diff of two reports IS the count delta only if nothing else moves between them.
            Cozo returns rows in engine order and the law registry in load order — neither is
            news, and a reader diffing two runs would read both as news."
    (doseq [fmt ["edn" "text"]]
      (let [out #(:out (run-on (build/vars->cozo [#'card-bad #'card-worse]) ["check" "--format" fmt]))]
        (is (= (out) (out)) (str "--format " fmt " is stable across runs"))))))

(defn- reversed-rows
  "`check` output with every offender row list reversed — a stand-in for the engine handing the
   same rows back in a different order, which is the thing the sort exists to absorb. The fixture
   alone cannot show it: two builds of one model assign eids the same way, so a report can look
   stable across runs while still being ordered by the engine."
  [violations]
  (mapv #(update % :offenders (comp vec reverse)) violations))

(deftest row-order-out-says-nothing-about-row-order-in
  (let [db  (build/vars->cozo [#'card-bad #'card-worse])
        raw (law/check db)]
    (is (< 1 (count (mapcat :offenders raw))) "precondition: more than one row to order")
    (testing "the edn report sorts on the names it prints"
      (is (= (cli/findings db raw) (cli/findings db (reversed-rows raw)))))
    (testing "the text report sorts on the forms it prints"
      (is (= (inst/violations-text db raw)
             (inst/violations-text db (reversed-rows raw)))))))

(deftest laws-are-ordered-by-the-pair-that-identifies-them
  (testing "`:key` is optional and most laws carry none, so the identifier across runs is the
            (structure, description) pair — and that is what orders the report"
    (let [db  (build/vars->cozo [#'card-bad #'card-worse])
          ord (mapv (juxt (comp str :structure) :law) (law/check db))]
      (is (= ord (sort ord))))))

;; ── report: measures, never decides ──────────────────────────────────────────

(defn- eid-of
  "The eid of the offender named `nm` in `violations` — what a selection would have to contain
   for that row to count as in scope."
  [db violations nm]
  (first (for [v violations, row (:offenders v), x row
               :when (and (int? x) (= nm (law/offender-label db x)))]
           x)))

(deftest a-report-counts-without-gating
  (testing "a project mid-migration runs this in CI to print the number, not to fail the build.
            Exit 1 would make it a gate, which is what `check` is for."
    (let [db (build/vars->cozo [#'card-bad #'card-worse])
          {:keys [code out]} (run-on db ["report"])]
      (is (= 0 code) "violations counted, and still exit 0")
      (is (re-find #"2 violations in the whole model" out)))))

(deftest an-undecidable-law-stops-a-report-whatever-the-scope
  (testing "an unevaluated law's offenders cannot be known to fall outside a scope, so a scoped
            report is no more decidable than an unscoped one"
    (with-redefs [law/check (fn [& _] (throw (ex-info "nope" {:unsupported [{:law "a law"}]})))]
      (doseq [args [["report"] ["report" "--select" "[(Module ?n)]"]]]
        (is (= 2 (:code (run-on (build/vars->cozo [#'card-good]) args)))
            (str args))))))

(deftest the-three-scope-counts-sum-to-the-whole
  (testing "totality is the property that lets a zero be read as a zero. A partition that dropped
            what it could not adjudicate would be a scoped verdict wearing a report's clothes."
    (let [db  (build/vars->cozo [#'card-bad #'card-worse])
          raw (law/check db)]
      (doseq [focus [nil #{} #{(eid-of db raw "Bad")} #{-1}]]
        (let [{:keys [counts laws]} (cli/tally raw focus)]
          (is (= (:total counts) (+ (:in counts) (:out counts) (:unadjudicable counts)))
              (str "focus " (pr-str focus)))
          (doseq [l laws]
            (is (= (:total l) (+ (:in l) (:out l) (:unadjudicable l)))
                (str "per-law, focus " (pr-str focus)))))))))

(deftest a-selection-narrows-the-count-and-nothing-else
  (let [db  (build/vars->cozo [#'card-bad #'card-worse])
        raw (law/check db)
        bad (eid-of db raw "Bad")]
    (is (= {:in 2 :out 0 :unadjudicable 0 :total 2} (:counts (cli/tally raw nil)))
        "no selection is the whole model, not an empty one")
    (is (= {:in 1 :out 1 :unadjudicable 0 :total 2} (:counts (cli/tally raw #{bad})))
        "and a selection moves rows between buckets without changing the total")))

(deftest a-row-no-selection-can-adjudicate-is-counted-as-such
  (testing "a law may bind a VALUE as its offender — an unresolvable type-reference reports the
            name it could not resolve, because the Schema carrying it has no eid anyone can act
            on. No node-selection can claim or disclaim such a row."
    (let [raw [{:structure :S :law "l" :offenders [["a-bare-name"] [7]]}]]
      (is (= {:in 0 :out 1 :unadjudicable 1 :total 2} (:counts (cli/tally raw #{})))
          "the value row is unadjudicable; the node row is merely out")
      (is (= {:in 2 :out 0 :unadjudicable 0 :total 2} (:counts (cli/tally raw nil)))
          "with no selection there is nothing to adjudicate against, so both are simply in"))))

(deftest report-names-offenders-only-for-the-rows-it-prints
  (testing "the naming pass is proportional to what is printed, not to the model — the same claim
            `--format text` already makes for check"
    (let [called (atom 0)
          db     (build/vars->cozo [#'card-bad #'card-worse])]
      (with-redefs [cli/findings (counting-findings called)]
        (is (= 0 (:code (run-on db ["report"]))) "the default format prints no offenders")
        (is (zero? @called) "…so it never names one")))))

(deftest report-refuses-nothing-check-refuses-and-check-still-refuses-it
  (testing "you may scope a report; you may not scope a verdict"
    (is (= 0 (:code (run-on (build/vars->cozo [#'card-bad]) ["report" "--select" "[(Module ?n)]"]))))
    (is (= 2 (:code (#'cli/run ["check" "--select" "[(Module ?n)]"]))))))

;; ── elements: the declared things, as data a program joins on ────────────────

(Card ^{:name "Good"} card-good-many {:card "many"})

(defn- elements-of
  "The `elements` answer for `db` and extra `args`, read back as data, keyed by element name."
  [db args]
  (let [{:keys [code out]} (run-on db (into ["elements"] args))]
    {:code code
     :by-name (into {} (map (juxt :name identity)) (:elements (edn/read-string out)))}))

(deftest elements-lists-every-authored-element-as-data
  (testing "each declared element comes back with its sort and a declaration digest, and the
            answer is not a verdict"
    (let [{:keys [code by-name]} (elements-of (build/vars->cozo [#'card-good #'card-bad]) [])]
      (is (= 0 code) "a listing never answers 1, whatever the laws say")
      (is (= #{"Good" "Bad"} (set (keys by-name))))
      (is (= :fukan.cli-test/Card (:sort (by-name "Good"))))
      (is (re-matches #"[0-9a-f]{64}" (:declaration (by-name "Good")))))))

(defn- listing-queries
  "The queries `element-rows` asks of a model of `n` cards."
  [n]
  (let [cards (vec (for [i (range n)
                         :let [sym (symbol (str "card-" i))]]
                     (do (binding [*ns* (the-ns 'fukan.cli-test)]
                           (eval `(Card ~(with-meta sym {:name (str "C" i)}) {:card "one"})))
                         (ns-resolve 'fukan.cli-test sym))))
        db    (build/vars->cozo cards)
        {:keys [value stats]} ((requiring-resolve 'fukan.cozo.db/with-stats) #(cli/element-rows db {}))]
    {:rows (count value) :queries (get-in stats [:queries :count])}))

(deftest a-listings-queries-do-not-grow-with-the-design
  ;; 2026-12-13, found by the consumer corpus (bench/): each element read its entity twice, three
  ;; queries a read — 26,927 queries to list nido's design, 32 batched
  (let [few (listing-queries 1) many (listing-queries 30)]
    (is (= [1 30] [(:rows few) (:rows many)]))
    (is (= (:queries few) (:queries many)))))

(deftest a-declaration-digest-moves-with-the-declaration-and-only-with-it
  (testing "a consumer learns an element changed by comparing digests, so two builds of one
            declaration must agree and a changed declaration must not"
    (let [digest #(:declaration (get-in (elements-of (build/vars->cozo [%]) []) [:by-name "Good"]))]
      (is (= (digest #'card-good) (digest #'card-good)) "the same declaration, built twice")
      (is (not= (digest #'card-good) (digest #'card-good-many)) "a slot value changed"))))

(defn- paired-fixture
  "A design Module `cli` holding an Operation, beside the extracted namespace `fukan.cli` and its
   function — the pairing `:qualified-suffix` makes, and the one this very file's subject has."
  []
  (build/tx-maps->cozo
   [{:db/id -1 :structure/of :fukan.common.vocab.code.module/Module :entity/id "design/cli" :entity/name "cli"}
    {:db/id -2 :structure/of :fukan.common.vocab.code.operation/Operation :entity/id "design/-main" :entity/name "-main"}
    {:rel/id "cli|child|-main" :rel/from -1 :rel/kind :child :rel/to -2}
    {:db/id -3 :structure/of :fukan.common.extraction.clojure.module/Ns :entity/id "code/fukan.cli" :entity/name "fukan.cli" :val/extracted true}
    {:db/id -4 :structure/of :fukan.common.extraction.clojure.operation/Fn :entity/id "code/-main" :entity/name "-main" :val/extracted true}
    {:rel/id "fukan.cli|child|-main" :rel/from -3 :rel/kind :child :rel/to -4}]))

(deftest an-element-carries-the-namespace-and-file-its-module-pairs-with
  (testing "a module names the namespace it corresponds to, a member names its module's, and the
            file is the one under the source root; extracted facts are not elements"
    (let [{:keys [code by-name]} (elements-of (paired-fixture) ["--src" "src"])]
      (is (= 0 code))
      (is (= #{"cli" "-main"} (set (keys by-name))) "the Ns and Fn facts are not listed")
      (is (= "fukan.cli" (:ns (by-name "cli"))))
      (is (= "fukan.cli" (:ns (by-name "-main"))) "the Operation inherits its module's namespace")
      (is (= "src/fukan/cli.clj" (:file (by-name "cli")))))))

(deftest an-element-that-pairs-with-nothing-names-no-namespace
  (testing "a guessed namespace would let a consumer read code the element never pairs with"
    (let [{:keys [by-name]} (elements-of (build/vars->cozo [#'card-good]) ["--src" "src"])]
      (is (not (contains? (by-name "Good") :ns)))
      (is (not (contains? (by-name "Good") :file))))))

(defstructure Pointer "Test fixture: a structure whose slot names other elements."
  {:to [:+ Card]})

(Pointer ^{:name "P"} pointer "points at two cards" {:to [card-good card-bad]})

(deftest an-element-carries-its-docstring-and-the-elements-its-slots-name
  (testing "what an element says and what it is about are read from the row, never from its form"
    (let [{:keys [by-name]} (elements-of (build/vars->cozo [#'pointer #'card-good #'card-bad]) [])]
      (is (= "points at two cards" (:doc (by-name "P"))))
      (is (= {:to (vec (sort [(:id (by-name "Good")) (:id (by-name "Bad"))]))}
             (:refs (by-name "P")))
          "each ref is the id of a row in the same listing, sorted")
      (is (not (contains? (by-name "Good") :doc)) "no docstring, no :doc")
      (is (not (contains? (by-name "Good") :refs))
          "a scalar slot names no element, so there is nothing to ref"))))

(deftest elements-refuses-a-source-root-that-is-not-there
  (testing "a missing root builds the design alone, and every element would come back unpaired —
            an absent :ns that means `nothing looked`, not `pairs with nothing`"
    (let [{:keys [code error]} (#'cli/run ["elements" "--src" "/no/such/source/root"])]
      (is (= 2 code))
      (is (re-find #"no source root at /no/such/source/root" error)))))

(deftest elements-answers-only-in-data
  (testing "it has one format, so asking for another is a question it cannot answer"
    (let [{:keys [code error]} (#'cli/run ["elements" "--format" "text"])]
      (is (= 2 code))
      (is (= "`--format` is not a flag `elements` takes" error)))))

;; ── domain: the Lexicon readings, as data ────────────────────────────────────

(defn- temp-dir [] (doto (java.io.File/createTempFile "fukan-domain" "") (.delete) (.mkdirs)))

(def ^:private no-design
  "A spec dir that is not there: the model then holds the planes the producers read and no
   authored design, which is all these answers are about."
  "no-design-here")

(defn- domain
  "`run` of `domain` with `args`, the composition root's extractor in the one slot for it and what
   was there put back after: another test registers its own — the Clojure facts alone — and the
   domain is the Lexicon producer's plane, which only the composition root's extractor reads."
  [& args]
  (let [was @@#'extraction/fact-extractor]
    (extraction/register-fact-extractor! @#'infra-model/extract-project-facts)
    (try (#'cli/run (into ["domain"] args))
         (finally (extraction/register-fact-extractor! was)))))

(deftest domain-answers-the-readings-and-never-judges
  (testing "over the reference shop and the library it uses, read as two roots: exit 0, and an
            answer a program reads back — every set a sorted vector"
    (let [{:keys [code out]} (domain "--src" "reference/shop/src,reference/web/src"
                                     "--spec-dirs" no-design)
          answer (edn/read-string out)]
      (is (= 0 code))
      (is (= #{:vocabularies :domain-map :context-map :footprint :languages :translators
               :unread-claims :coverage :unspoken :decider}
             (set (keys answer))))
      (is (= ["web"] (get-in answer [:vocabularies "shop" :draws-on])))
      (is (= {"shop" [14 2 21] "web" [4 0 6]}
             (update-vals (:coverage answer) (juxt :spoken :through :total))))
      (is (= [["web" "web.session" "web.session/id"] ["web" "web.session" "web.session/started"]]
             (filterv #(= "web" (first %)) (:unspoken answer))))
      (is (= [{:ns "shop.front" :fn "customer" :vocabularies ["shop" "web"]}
              {:ns "shop.front" :fn "receipt" :vocabularies ["shop" "web"]}]
             (:translators answer)))))
  (testing "as text, a person's summary of the same answer"
    (let [{:keys [code out]} (domain "--src" "reference/shop/src,reference/web/src"
                                     "--spec-dirs" no-design "--format" "text")]
      (is (= 0 code))
      (is (re-find #"(?m)^shop: 6 shapes, 14/21 attributes spoken \(2 through embedding\), draws on web$" out))
      (is (re-find #"(?m)^  unspoken  web\.session  web\.session/started$" out)))))

(deftest a-project-declaring-no-domain-answers-empty-not-an-error
  (let [src (temp-dir)]
    (spit (java.io.File. src "plain.clj") "(ns plain)\n(defn f [x] x)\n")
    (let [{:keys [code out]} (domain "--src" (str src) "--spec-dirs" no-design)]
      (is (= 0 code))
      (is (= {:vocabularies {} :domain-map {:entities [] :parts [] :references []} :context-map []
              :footprint [] :languages [] :translators [] :unread-claims [] :coverage {}
              :unspoken []
              :decider {:commands   {:enacted 0 :realized 0 :unrealized []}
                        :events     {:total 0 :emitted 0 :applied 0 :unapplied [] :unemitted []}
                        :folds      {:total 0 :read-whole 0 :read-in-part []}
                        :attributes {:placed 0 :written 0 :enclosed [] :unwritten [] :derived []}}}
             (edn/read-string out))))))

(deftest domain-refuses-a-source-that-is-not-there
  (testing "an empty answer would read as `declares no domain` when nothing had looked"
    (let [{:keys [code error]} (domain "--src" "no/such/root")]
      (is (= 2 code))
      (is (re-find #"no source at no/such/root" error)))))

;; ── several questions of one model, built once ──────────────────────────────

(deftest several-questions-answer-each-as-alone-and-build-the-model-once
  (let [db      (build/vars->cozo [#'card-good #'card-bad])
        builds  (atom 0)
        alone   (fn [args] (with-redefs [infra-model/load-model (fn [_] db)] (#'cli/run args)))
        {:keys [code out]}
        (with-redefs [infra-model/load-model (fn [_] (swap! builds inc) db)]
          (#'cli/run ["--src" "src" "check" "elements" "report" "--format" "count"]))
        answers (edn/read-string out)]
    (is (= [["check"] ["elements"] ["report" "--format" "count"]] (mapv :asked answers)))
    (is (= [(alone ["check" "--src" "src"]) (alone ["elements"]) (alone ["report" "--format" "count"])]
           (mapv #(select-keys % [:code :out]) answers))
        "each answer is exactly what its question asked alone answers")
    (is (= 1 @builds) "three questions of one model, one build")
    (is (= 1 code) "the worst of the answers: check found Bad, the listing and the counts are 0")))

(deftest the-model-flags-may-come-before-a-single-verb
  (let [db (build/vars->cozo [#'card-bad])]
    (is (= (run-on db ["check" "--src" "src" "--format" "text"])
           (run-on db ["--src" "src" "check" "--format" "text"]))))
  (testing "a model flag before the verb is offered to it; one it does not consume is not refused"
    (is (= 0 (:code (#'cli/run ["--src" "src" "selection"])))))
  (testing "written after the verb, it is refused as ever"
    (is (= "`--src` is not a flag `selection` takes" (:error (#'cli/run ["selection" "--src" "src"]))))))

(deftest an-invocation-is-one-model
  (testing "a model flag after a verb, when several are asked, is refused before anything is asked"
    (let [{:keys [code error]} (#'cli/run ["check" "--src" "a" "elements" "--src" "b"])]
      (is (= 2 code))
      (is (re-find #"`--src` is given after `check`" error))))
  (testing "given before and after one verb, which was meant is not guessed"
    (is (re-find #"given both before and after" (:error (#'cli/run ["--src" "a" "check" "--src" "b"])))))
  (testing "a question's flag before the first verb shapes no question"
    (is (re-find #"`--format` shapes a question" (:error (#'cli/run ["--format" "text" "check"])))))
  (testing "view and explore are asked alone"
    (is (re-find #"`view` is asked alone" (:error (#'cli/run ["check" "view" "--nest" "child"]))))))

(deftest a-flags-value-is-never-read-as-a-verb
  (is (= [["--src" "check"] [["view" "--root" "check"] ["describe"]]]
         (#'cli/split-questions ["--src" "check" "view" "--root" "check" "describe"]))))

(deftest retrace-carries-the-records-naming-what-moved
  (let [f   (java.io.File/createTempFile "fukan-retrace" ".edn")
        rec (fn [id subject trace] {:id id :subject subject :aspect :truth :verdict :holds :by "judge"
                                    :at #inst "2026-12-20T00:00:00Z" :trace trace})]
    (try
      (spit f (str (pr-str (rec "e1" "a.b/c" [["a.b/c" "d1"] ["a.b/m" "d2"]])) "\n"
                   (pr-str (rec "e2" "x.y/z" [["x.y/z" "d3"]])) "\n"))
      (let [{:keys [code out]} (#'cli/run ["retrace" "--ledger" (str f) "--rename" "a.b/c=a.m/c"])
            carried (mapv edn/read-string (str/split-lines out))]
        (is (= 0 code))
        (is (= 1 (count carried)) "only the record naming what moved")
        (is (= "a.m/c" (:subject (first carried))))
        (is (= [["a.m/c" "d1"] ["a.b/m" "d2"]] (:trace (first carried))) "its digests are the original's")
        (is (str/starts-with? (:id (first carried)) "e1~") "its id names the record it copies"))
      (testing "without a rename it is refused, never answered empty"
        (is (= 2 (:code (#'cli/run ["retrace" "--ledger" (str f)])))))
      (finally (.delete f)))))

(deftest a-source-root-may-be-several
  (let [a (.toFile (java.nio.file.Files/createTempDirectory "fukan-root-a" (make-array java.nio.file.attribute.FileAttribute 0)))
        b (.toFile (java.nio.file.Files/createTempDirectory "fukan-root-b" (make-array java.nio.file.attribute.FileAttribute 0)))
        f (java.io.File. b "lib/frame.clj")]
    (try
      (.mkdirs (.getParentFile f))
      (spit f "(ns lib.frame)")
      (testing "a namespace's file is found under whichever root holds it"
        (is (= (str f) (#'cli/source-file (str a "," b) "lib.frame"))))
      (testing "the build is handed every root"
        (is (= [(str a) (str b)] (#'cli/src-roots (str a "," b))))
        (is (= "src" (#'cli/src-roots "src")) "one root stays one"))
      (finally (.delete f) (.delete (.getParentFile f)) (.delete a) (.delete b)))))
