(ns fukan.model.pipeline-test
  "Smoke test for the lean-kernel pipeline (decision (ii)): build-model ingests
   the defstructure canvas specs into one structure substrate db, which is the
   model. (Successor to the deleted smoke / roundtrip tests of the old map
   pipeline + Phase-6 analyzer.)"
  (:require [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]
            [fukan.cozo.build :as build]
            [fukan.cozo.query :as cq]
            ;; loaded for its side-effect: registers the Cozo check engine so (law/check db) dispatches to it
            [fukan.cozo.law :as law]
            [fukan.canvas.core.structure :as s :refer [defstructure]]
            [fukan.common.typing.malli :as dialect]
            ;; loaded for its side-effect: the composition root registers the Clojure fact extractor
            ;; the extraction-provenance test builds through (isolation — peers must not supply it)
            [fukan.infra.model]
            [fukan.model.pipeline :as pipeline]
            [fukan.common.vocab.code.kind :refer [Kind]]
            [fukan.canvas.core.lens :refer [Projection]]))

;; tags are ns-qualified; tests pass a short handle and match by its name (the Cozo mirror
;; stringifies :structure/of → re-keywordize the cell before `name`).
(defn- names-of [db tag]
  (->> (cq/q '[:find ?n ?t :where [?e :structure/of ?t] [?e :entity/name ?n]] db)
       (filter (fn [[_ t]] (= (name tag) (name (keyword t))))) (map first) set))

;; ── ad-hoc dbs built from top-level value defs (assembled per test) ──────────

;; refined [:enum …] slot validation (relocated from the retired MetaSlot) — Task 3
(defstructure ECard "Test fixture: a structure with a refined enum slot."
  {:card [:enum "one" "many"]})
(ECard ^{:name "Bad"} ec-bad {:card "lots"})


;; an arrow-shaped Kind — Task 4 (scalars only, so render round-trips exactly)
(Kind ^{:name "Arrow"} k-arrow [:=> [:catn [:code-root :string]] :int])

;; a map-of-shaped Kind — Task 5
(Kind ^{:name "MapOf"} k-mapof [:map-of :string :int])

(deftest arrow-schema-round-trips
  (testing "a [:=> [:catn …] Out] Kind body reflects and renders back to the same malli form"
    (let [db    (build/vars->cozo [#'k-arrow])
          seid  (ffirst (cq/q '[:find ?s :where [?e :entity/name "Arrow"]
                                       [?r :rel/from ?e] [?r :rel/kind :shape] [?r :rel/to ?s]] db))]
      (is (= [:=> [:catn [:code-root :string]] :int] (dialect/render db seid))))))

(deftest map-of-schema-round-trips
  (testing "a [:map-of K V] Kind body reflects and renders back"
    (let [db   (build/vars->cozo [#'k-mapof])
          seid (ffirst (cq/q '[:find ?s :where [?e :entity/name "MapOf"]
                                      [?r :rel/from ?e] [?r :rel/kind :shape] [?r :rel/to ?s]] db))]
      (is (= [:map-of :string :int] (dialect/render db seid))))))

;; a Kind authored with a positional record shape — Task 2
(Kind ^{:name "Vshape"} k-vshape [:map [:law :string] [:offenders [:vector :int]]])
(Kind ^{:name "Opaque"} k-opaque "an opaque external — no body")

(deftest kind-carries-a-positional-schema-shape
  (testing "a positional malli body becomes the Kind's :shape Schema subgraph; opaque stays bodyless"
    (let [db (build/vars->cozo [#'k-vshape #'k-opaque])
          shape-kind (fn [nm] (ffirst (cq/q '[:find ?k :in $ ?nm
                                             :where [?e :entity/name ?nm]
                                                    [?r :rel/from ?e] [?r :rel/kind :shape] [?r :rel/to ?s]
                                                    (is ?s :fukan.common.typing.malli/Schema) [?s :val/kind ?k]] db nm)))]
      (is (= "map" (shape-kind "Vshape")) "the record shape reflects as a :map Schema")
      (is (nil? (shape-kind "Opaque"))    "an opaque Kind has no :shape relation"))))

(deftest build-model-ingests-canvas-specs-into-a-structure-db
  (testing "the model is the merged structure db over the canvas/ defstructure specs"
    (let [db (pipeline/build-model nil)]
      (is (contains? (names-of db :Module) "infra-model")
          "the canvas/infra/model spec is discovered and ingested")
      ;; infra is now modelled with the fukan-on-fukan grammar (Operation/Kind), not
      ;; the (evicted) base Function/Type vocab; subset since other specs add more
      (is (set/subset? #{"load-model" "get-model" "refresh-model"} (names-of db :Operation)))
      (is (set/subset? #{"StructureDb" "Path"} (names-of db :Kind)))
      (is (empty? (law/check db))
          "the whole self-model satisfies every structure's laws"))))

(deftest pipeline-links-across-to-canvas-source
  (testing "build-model is a thin entry point whose :calls link to canvas-source/extraction"
    (let [db (pipeline/build-model nil)]
      (is (contains? (names-of db :Module) "model-pipeline")
          "the canvas/pipeline/model spec is ingested")
      ;; post-prune the pipeline subsystem is build-model, plus the two operations through
      ;; which a design producer derives from the design (`produced-planes`, `build-produced`)
      ;; — the ingest/union machinery lives in canvas-source now, not duplicated here
      (is (= #{"build-model" "build-produced" "produced-planes"}
             (set (cq/q '[:find [?n ...]
                     :where [?m :entity/name "model-pipeline"]
                            [?cr :rel/kind :child] [?cr :rel/from ?m] [?cr :rel/to ?c]
                            [?c :structure/of :fukan.common.vocab.code.operation/Operation] [?c :entity/name ?n]]
                   db)))
          "model.pipeline exposes the build and the producers' build — no stale duplicate ingest")
      ;; the seams: build-model's cross-module :delegates resolve to canvas-source's namespace-load
      ;; and to the target extractor's facts (design + code unified natively in Cozo)
      (is (= ["require-canvas-namespaces!"]
             (cq/q '[:find [?bn ...]
                     :where [?mp :entity/name "model-pipeline"]
                            [?cm :rel/kind :child] [?cm :rel/from ?mp] [?cm :rel/to ?bm]
                            [?bm :entity/name "build-model"]
                            [?r :rel/from ?bm] [?r :rel/kind :delegates] [?r :rel/to ?b]
                            [?cs :entity/name "canvas-source"]
                            [?cc :rel/kind :child] [?cc :rel/from ?cs] [?cc :rel/to ?b]
                            [?b :entity/name ?bn]]
                   db))
          "build-model delegates to canvas-source's require-canvas-namespaces! (its exposed API)")
      (is (= ["extract-facts"]
             (cq/q '[:find [?en ...]
                    :where [?mp :entity/name "model-pipeline"]
                           [?cm :rel/kind :child] [?cm :rel/from ?mp] [?cm :rel/to ?bm]
                           [?bm :entity/name "build-model"]
                           [?r :rel/from ?bm] [?r :rel/kind :delegates] [?r :rel/to ?e]
                           [?ex :entity/name "extraction"]
                           [?ec :rel/kind :child] [?ec :rel/from ?ex] [?ec :rel/to ?e]
                           [?e :entity/name ?en]]
                  db))
          "build-model calls extraction/extract-facts — the design↔code seam, via the plug-point"))))

(deftest the-structuredb-kind-is-one-shared-owned-node
  (testing "the StructureDb Kind is a single node owned by core.substrate (its node home);
            subsystems reference it (no per-subsystem Model/Db redeclaration)"
    (let [db (pipeline/build-model nil)]
      (is (= 1 (count (cq/q '[:find ?k :where [?k :structure/of :fukan.common.vocab.code.kind/Kind] [?k :entity/name "StructureDb"]] db)))
          "exactly one StructureDb Kind node")
      (is (= ["core-substrate"]
             (cq/q '[:find [?mn ...]
                    :where [?k :entity/name "StructureDb"] [?k :structure/of :fukan.common.vocab.code.kind/Kind]
                           [?r :rel/kind :child] [?r :rel/from ?m] [?r :rel/to ?k] [?m :entity/name ?mn]]
                  db))
          "core.substrate is its sole owner (the db it constructs)")
      (is (= 1 (count (cq/q '[:find ?s
                             :where [?s :structure/of :fukan.common.typing.malli/Schema] [?s :val/kind "ref"]
                                    [?s :val/ref "StructureDb"]]
                           db)))
          "the ref-schema naming it is one value-identified node, reused across every subsystem"))))

(deftest canvas-source-effects-are-captured-and-value-identified
  (testing "Operation effects are recorded; :io (performed by several stages) is one shared node"
    (let [db (pipeline/build-model nil)]
      (is (= 1 (count (cq/q '[:find ?e :where [?e :structure/of :fukan.common.vocab.code.effect/Effect] [?e :val/name "io"]] db)))
          "the :io effect is value-identified across every stage that performs it")
      (is (seq (cq/q '[:find ?r
                      :where [?b :structure/of :fukan.common.vocab.code.operation/Operation] [?b :entity/name "require-canvas-namespaces!"]
                             [?r :rel/from ?b] [?r :rel/kind :performs] [?r :rel/to ?e]
                             [?e :structure/of :fukan.common.vocab.code.effect/Effect] [?e :val/name "io"]]
                    db))
          "require-canvas-namespaces! performs :io"))))

(deftest kernel-meta-model-captures-structure-composition
  (testing "the reflexive kernel model: 'a structure = slots + laws' reads off the
            REFLECTED grammar (the hand-modelled defstructure-layer Concepts are gone);
            the hand-modelled remainder is the substrate (Node, Relation)"
    (let [db (pipeline/build-model nil)]
      (is (contains? (names-of db :Module) "core-structure"))
      (is (= #{"tag" "value" "law" "eq" "sub"}
             (set (cq/q '[:find [?l ...]
                         :where [?st :structure/of :fukan.canvas.core.reflect/Structure]
                                [?st :val/tag ":fukan.canvas.core.reflect/Structure"]
                                [?r :rel/from ?st] [?r :rel/label ?l]] db)))
          "the Structure meta-structure's own reified slots — the strange loop")
      (is (= ":fukan.canvas.core.reflect/Law"
             (ffirst (cq/q '[:find ?lt
                            :where [?st :structure/of :fukan.canvas.core.reflect/Structure]
                                   [?st :val/tag ":fukan.canvas.core.reflect/Structure"]
                                   [?r :rel/from ?st] [?r :rel/label "law"] [?r :rel/to ?t]
                                   [?t :structure/of :fukan.canvas.core.reflect/Structure] [?t :val/tag ?lt]] db)))
          "Structure.law targets the reified Law structure (composition)")
      (is (= #{"from" "to" "kind" "label" "order"}
             (set (cq/q '[:find [?k ...]
                         :where [?kind :structure/of :fukan.common.vocab.code.kind/Kind] [?kind :entity/name "Relation"]
                                [?sr :rel/from ?kind] [?sr :rel/kind :shape] [?sr :rel/to ?schema]
                                [?fr :rel/from ?schema] [?fr :rel/kind :field] [?fr :rel/to ?f]
                                (is ?f :fukan.common.typing.malli/SchemaField) [?f :val/key ?k]] db)))
          "the substrate Relation is a Kind whose :shape is a :map of its fields"))))

(deftest refined-enum-slot-catches-out-of-set-value
  (testing "a refined [:enum …] scalar slot rejects an out-of-enum value via its generated law"
    (let [bad (build/vars->cozo [#'ec-bad])]
      (is (contains? (set (map :law (law/check bad)))
                     "ECard.card value must satisfy [:enum \"one\" \"many\"]")))))

(deftest a-plain-build-ships-no-reading-projections
  (testing "with the principles layer cut, fukan ships no reading Projections; still no Lens instances"
    (let [db (pipeline/build-model nil)]
      (is (empty? (names-of db :Projection))
          "no shipped readings on a plain build (the principled readings were cut)")
      (is (empty? (names-of db :Lens))
          "foci stay inline — no standalone Lens nodes"))))

(deftest extraction-provenance-is-kernel-stamped
  (testing "the BUILD stamps fact-stratum at the merge — extracted Ns/Fn carry it, values never do"
    (let [db (pipeline/build-model "src")]
      (is (seq (cq/q '[:find ?m :where [?m :structure/of :fukan.common.extraction.clojure.module/Ns]
                       [?m :val/extracted true]] db))
          "extracted namespaces (Ns) carry the provenance attribute (kernel-stamped)")
      (is (seq (cq/q '[:find ?o :where [?o :structure/of :fukan.common.extraction.clojure.operation/Fn]
                       [?o :val/extracted true]] db))
          "extracted functions (Fn) carry it too")
      (is (empty? (cq/q '[:find ?e :where [?e :structure/of :fukan.common.vocab.code.effect/Effect]
                          [?e :val/extracted true]] db))
          "^:value Effect nodes are stratum-free — never stamped"))))
