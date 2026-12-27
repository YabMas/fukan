(ns fukan.common.typing.render-test
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [fukan.cozo.query :as cq]
            [fukan.cozo.build :as build]
            [fukan.cozo.law]
            [fukan.canvas.core.structure :as s :refer [defstructure]]
            [fukan.canvas.core.typing :as typing]
            ;; the malli dialect: Schema (the clj-kondo hook) + its render bridge
            [fukan.common.typing.malli :as malli :refer [Schema]]
            ;; Kind — the named type a `ref` schema points at via :names.
            [fukan.common.vocab.code.kind :refer [Kind]]))

(use-fixtures :each
  (fn [t] (typing/register-type-dialect! {:render malli/render}) (t)))

(defstructure RenderHolder
  "Test fixture: carries one Schema so the reader expands native malli literals."
  {:schema Schema})

(Kind Socket)

(RenderHolder h-port  {:schema [:int {:min 1 :max 65535}]})
(RenderHolder h-addr  {:schema [:map [:street :string] [:zip {:optional true} :string]]})
(RenderHolder h-color {:schema [:enum :red :green :blue]})
(RenderHolder h-tags  {:schema [:vector :keyword]})
(RenderHolder h-kw    {:schema :keyword})
(RenderHolder h-ref   {:schema Socket})
(RenderHolder h-or    {:schema [:or :int :string]})
(RenderHolder h-tup   {:schema [:tuple :string :int :keyword]})
(RenderHolder h-may   {:schema [:maybe :string]})

(defn- db [] (build/vars->cozo [#'Socket #'h-port #'h-addr #'h-color #'h-tags #'h-kw #'h-ref #'h-or #'h-tup #'h-may]))
(defn- root [db kind] (ffirst (cq/q '[:find ?s :in $ ?k :where (is ?s :fukan.common.typing.malli/Schema) [?s :val/kind ?k]] db kind)))

(deftest renders-scalar-with-constraints
  (let [d*  (db)
        ;; pick the constrained int specifically — h-or contributes a bare :int
        eid (ffirst (cq/q '[:find ?s :where (is ?s :fukan.common.typing.malli/Schema) [?s :val/kind "int"] [?s :val/min _]] d*))]
    (is (= [:int {:min 1 :max 65535}] (typing/render-type d* eid)))))

(deftest renders-collection
  (let [d* (db)]
    (is (= [:vector :keyword] (typing/render-type d* (root d* "vector"))))))

(deftest renders-map-with-optional
  (let [d*   (db)
        form (typing/render-type d* (root d* "map"))]
    (testing "map renders to a :map head"
      (is (= :map (first form))))
    (testing "fields (an unordered `many` slot) compared as a set"
      (is (= #{[:street :string] [:zip {:optional true} :string]} (set (rest form)))))))

(deftest renders-enum
  (let [d*   (db)
        form (typing/render-type d* (root d* "enum"))]
    (testing "enum renders to an :enum head"
      (is (= :enum (first form))))
    (testing "choices (an unordered `many` slot) compared as a set"
      (is (= #{:red :green :blue} (set (rest form)))))))

(RenderHolder h-kw-x  {:schema [:enum :x]})
(RenderHolder h-str-x {:schema [:enum "x"]})

(deftest enum-member-type-is-stored-and-round-trips
  (let [d* (build/vars->cozo [#'h-kw-x #'h-str-x])
        of-holder (fn [n] (ffirst (cq/q '[:find ?s :in $ ?n
                                         :where [?h :entity/name ?n]
                                                [?r :rel/from ?h] [?r :rel/kind :schema] [?r :rel/to ?s]]
                                       d* n)))]
    (testing "keyword and string members render back as authored"
      (is (= [:enum :x]  (typing/render-type d* (of-holder "h-kw-x"))))
      (is (= [:enum "x"] (typing/render-type d* (of-holder "h-str-x")))))
    (testing "[:enum :x] and [:enum \"x\"] are DISTINCT values — member type enters identity"
      (is (not= (of-holder "h-kw-x") (of-holder "h-str-x"))))))

(deftest scalar-without-constraints-renders-bare
  (let [d* (db)]
    (is (= :keyword (typing/render-type d* (root d* "keyword"))))))

(deftest renders-ref
  (let [d* (db)]
    (is (= :Socket (typing/render-type d* (root d* "ref"))))))

(deftest renders-or
  (let [d* (db)]
    (is (= [:or :int :string] (typing/render-type d* (root d* "or"))))))

(deftest renders-tuple
  ;; :of is ordered and now deterministic — the tuple must round-trip EXACTLY,
  ;; element order preserved (a buggy reader scrambled/collapsed these).
  (let [d* (db)]
    (is (= [:tuple :string :int :keyword] (typing/render-type d* (root d* "tuple"))))))

(deftest renders-maybe
  (testing "malli's own spelling for optional survives the round trip. It is kept as its own
            kind rather than normalized to [:or X :nil] — the two mean the same thing, and a
            print-dual that returned the one the author did not write is a print-dual that
            rewrites code. It matters beyond tidiness: `:maybe` used to THROW at extraction, so
            a project whose annotations already used it could not build a model at all."
    (let [d* (db)]
      (is (= [:maybe :string] (typing/render-type d* (root d* "maybe")))))))

(RenderHolder h-star  {:schema [:* :any]})
(RenderHolder h-plus  {:schema [:+ :string]})
(RenderHolder h-opt   {:schema [:? :int]})
(RenderHolder h-varargs
  {:schema [:=> [:catn [:path :string] [:rest [:* :any]]] :any]})

(deftest renders-regex-sequence-ops
  (testing "malli's repetition ops are how a VARARGS parameter is typed. Refusing them made
            every varargs function untypeable — 110 of nido's 1165 public functions and 5 of
            fukan's 128 — which is not an edge case but an eighth of a real codebase's surface."
    (let [d* (build/vars->cozo [#'h-star #'h-plus #'h-opt])]
      (is (= [:* :any]    (typing/render-type d* (root d* "*"))))
      (is (= [:+ :string] (typing/render-type d* (root d* "+"))))
      (is (= [:? :int]    (typing/render-type d* (root d* "?")))))))

(deftest a-varargs-signature-round-trips
  (testing "the whole point: an arrow whose last parameter repeats"
    (let [d* (build/vars->cozo [#'h-varargs])]
      (is (= [:=> [:catn [:path :string] [:rest [:* :any]]] :any]
             (typing/render-type d* (root d* "=>")))))))

(RenderHolder h-multi
  {:schema [:function [:=> [:catn [:project :string]] :any]
                      [:=> [:catn [:project :string] [:live-names :any]] :any]]})

(deftest renders-multi-arity-function
  (testing "malli's own spelling for a function with several shapes. It matters beyond
            completeness: it is what lets a MULTI-ARITY operation be typed without fukan
            inventing an arity vocabulary of its own — the dialect already owns what a
            function type is, so `[:function …]` is one more kind here rather than a new slot
            on Operation."
    (let [d* (build/vars->cozo [#'h-multi])]
      (is (= [:function [:=> [:catn [:project :string]] :any]
                        [:=> [:catn [:project :string] [:live-names :any]] :any]]
             (typing/render-type d* (root d* "function")))))))

(RenderHolder h-positional {:schema [:=> [:cat :string :int] :boolean]})
(RenderHolder h-named      {:schema [:=> [:catn [:path :string] [:depth :int]] :boolean]})

(deftest both-malli-input-spellings-round-trip
  (testing "`[:cat …]` was rejected until 2026-08-29 — a rule fukan invented, and an incoherent
            one, since the fact tier dropped names anyway. Both are malli's, both are stored, and
            each renders back as authored."
    (let [d* (build/vars->cozo [#'h-positional #'h-named])
          of-holder (fn [n] (ffirst (cq/q '[:find ?s :in $ ?n
                                            :where [?h :entity/name ?n] [?r :rel/from ?h]
                                                   [?r :rel/kind :schema] [?r :rel/to ?s]]
                                          d* n)))]
      (is (= [:=> [:cat :string :int] :boolean] (typing/render-type d* (of-holder "h-positional"))))
      (is (= [:=> [:catn [:path :string] [:depth :int]] :boolean]
             (typing/render-type d* (of-holder "h-named"))))
      (testing "and they are DISTINCT nodes — the name is in the arrow's value identity, which is
                why adherence compares positions rather than node identity"
        (is (not= (of-holder "h-positional") (of-holder "h-named")))))))
