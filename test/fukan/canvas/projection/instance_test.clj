(ns fukan.canvas.projection.instance-test
  "The instance print-dual: author instances, assemble, render them back, and
   compare against what was authored — the round-trip is the test (the sibling
   of the grammar print-dual's round-trip, one stratum down)."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [fukan.canvas.core.structure :as s :refer [defstructure]]
            [fukan.cozo.build :as build]
            [fukan.cozo.query :as cq]
            ;; loaded for its side-effect: registers the Cozo check engine so (law/check cozo-db) dispatches to it
            [fukan.cozo.law :as law]
            [fukan.canvas.projection.instance :as inst]
            ;; Schema: the INode :shape slot target (reader-expanded malli literals)
            [fukan.common.typing.malli :refer [Schema]]))

;; ── fixture vocab: every instance-surface feature ─────────────────────────────

(defstructure ITarget "A named reference target.")

(defstructure ^:value IVal
  "An anonymous value of two parts — authored, and so rendered, as an expression form."
  {:n    :int
   :unit [:? :string]})

(defstructure ^:value IMark
  "A literal atom: one scalar slot, so it is authored as the bare scalar."
  {:name :keyword})

(defstructure INode
  "Fixture: scalars, payload, one/optional/plural refs, labels, values, a Schema."
  {:title  :string
   :flag   [:? :boolean]
   :query  [:? {:payload :q} :string]
   :main   ITarget
   :links  [:* ITarget]
   :vals   [:* IVal]
   :marks  [:* IMark]
   :shape  [:? Schema]}
  (law "no node may be titled \"bad\""
    {:key :instance-test/no-node-may-be-titled-bad
     :offenders [?n]
     :where [[?n :val/title "bad"]]}))

(ITarget t-a)
(ITarget ^{:name "B"} t-b)

(ITarget prose
  "A first line.

   A second paragraph, with a \"quoted\" word in it.")

(INode full
  "A node exercising every encoding."
  {:title "x"
   :query ["the recap" '[[?n :structure/of _]]]
   :main  t-a
   :links [[edge t-a] t-b]
   :vals  [(IVal {:n 1}) (IVal {:n 2})]
   :marks [:red :blue]
   :shape [:vector :keyword]})

(INode bare {:title "y" :main t-a})

(INode ^{:name "bad"} offender {:title "bad" :main t-a})

(defn- db []
  (build/vars->cozo [#'t-a #'t-b #'prose #'full #'bare #'offender]))

(defn- by-name [db n]
  (ffirst (cq/q '[:find ?e :in $ ?n :where [?e :entity/name ?n]] db n)))

;; ── the round-trip ────────────────────────────────────────────────────────────

(deftest instance-form-round-trips-the-authoring
  (let [d* (db)
        f  (inst/instance-form d* (by-name d* "full"))]
    (is (= '(INode full
              "A node exercising every encoding."
              {:title "x"
               :query ["the recap" [[?n :structure/of _]]]
               :main  t-a
               :links [[edge t-a] t-b]
               :vals  [(IVal {:n 1}) (IVal {:n 2})]
               :marks [:red :blue]
               :shape [:vector :keyword]})
           f)
        "the rendered form IS the authored form (payload as parsed data, like the grammar dual)")))

(deftest name-override-is-recovered-as-meta
  (let [d* (db)
        [_ nm] (inst/instance-form d* (by-name d* "B"))]
    (is (= 't-b nm) "the name position is the binding var")
    (is (= "B" (:name (meta nm))) "the differing entity name rides ^{:name …} metadata")))

(deftest absent-optionals-are-omitted
  (let [d* (db)
        [_ _ m] (inst/instance-form d* (by-name d* "bare"))]
    (is (= {:title "y" :main 't-a} m) "absent optional slots leave no map entry")))

(deftest slotless-instance-renders-headline-only
  (let [d* (db)
        f  (inst/instance-form d* (by-name d* "t-a"))]
    (is (= '(ITarget t-a) f))))

(deftest anonymous-value-renders-as-expression-form
  (let [d* (db)
        [_ _ _doc m] (inst/instance-form d* (by-name d* "full"))]
    (is (= '[(IVal {:n 1}) (IVal {:n 2})] (:vals m))
        "value targets recurse into anonymous expression forms")
    (is (= [:red :blue] (:marks m))
        "a literal atom renders as the bare scalar it was authored as, a keyword as a keyword")))

;; ── text renders ──────────────────────────────────────────────────────────────

(deftest instance-text-formats-the-authored-shape
  (let [d* (db)
        txt (inst/instance-text d* (by-name d* "bare"))]
    (is (= (str "(INode bare\n"
                "  {:title \"y\"\n"
                "   :main  t-a})")
           txt))))

(deftest a-multi-line-docstring-renders-as-it-was-authored
  ;; `pr-str` escapes the newlines, so a paragraph of documentation came back as one
  ;; line with \n in it — unreadable, and not the authored form this projection claims
  ;; to render. It matters now that a session briefing is written from these.
  (let [d*  (db)
        txt (inst/instance-text d* (by-name d* "prose"))]
    (is (= (str "(ITarget prose\n"
                "  \"A first line.\n"
                "\n"
                "   A second paragraph, with a \\\"quoted\\\" word in it.\")")
           txt))
    (is (not (str/includes? txt "\\n"))
        "a real newline, not an escaped one")))

(deftest focus-text-renders-a-clause-selected-slice
  (let [d* (db)
        txt (inst/focus-text d* '[(ITarget ?n)])]
    (is (str/includes? txt "(ITarget t-a)"))
    (is (str/includes? txt "(ITarget ^{:name \"B\"} t-b)"))))

(deftest violations-quote-the-offending-form
  (let [d*  (db)
        out (inst/violations-text d* (filter #(= "no node may be titled \"bad\"" (:law %))
                                             (law/check d*)))]
    (is (str/includes? out "✗ no node may be titled \"bad\""))
    (is (str/includes? out "(INode ^{:name \"bad\"} offender")
        "the offender appears as its authored form, fix-adjacent")
    (is (= "No violations — every law holds." (inst/violations-text d* [])))))

(deftest an-offender-cell-is-rendered-once-however-often-it-repeats
  (testing "offender rows repeat their cells by CONSTRUCTION, not by accident: a law that binds an
            edge names both of its endpoints' groupings in every row it produces, so on brian 627
            rows × 4 cells resolved to 400 distinct nodes and each Band re-rendered an authored
            form carrying up to 121 prefixes — 13.4s of pure repetition. The render is memoized for
            the duration of one call, so the db reads must not grow with the repetition."
    (let [d*     (db)
          eid    (ffirst (cq/q '[:find ?e :where [?e :entity/name "bad"]] d*))
          reads  (fn [rows]
                   (let [n (atom 0), orig cq/entity]
                     (with-redefs [cq/entity (fn [& a] (swap! n inc) (apply orig a))]
                       (inst/violations-text d* [{:structure :x/T :law "l" :offenders rows}]))
                     @n))
          once   (reads [[eid]])
          eight  (reads [[eid eid] [eid eid] [eid eid] [eid eid]])]
      (is (pos? once) "precondition: rendering an offender reads the db")
      (is (= once eight) "eight occurrences of one node cost one render")
      (is (= 8 (count (re-seq #"\(INode \^\{:name \"bad\"\}"
                              (inst/violations-text
                               d* [{:structure :x/T :law "l"
                                    :offenders [[eid eid] [eid eid] [eid eid] [eid eid]]}]))))
          "…and the report still shows the form under every one of them"))))
