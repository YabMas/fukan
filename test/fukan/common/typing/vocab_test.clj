(ns fukan.common.typing.vocab-test
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.cozo.build :as build]
            [fukan.cozo.query :as cq]
            ;; loaded for its side-effect: registers the Cozo check engine so (law/check db) dispatches to it
            [fukan.cozo.law :as law]
            [fukan.canvas.core.structure :as s :refer [defstructure]]
            ;; SchemaField/SchemaChoice are referred (though only Schema is called
            ;; directly) so clj-kondo resolves their instance-macro hooks.
            [fukan.common.typing.malli :as malli :refer [Schema SchemaField SchemaChoice]]
            ;; Kind — the named type a `ref`/`[:vector …]`/`[:map …]` schema points
            ;; at via :names.
            [fukan.common.vocab.code.kind :refer [Kind]]))

;; A thin holder lets us exercise reader-expansion (Schema has a reader, so
;; when it's a slot target, native malli literals are expanded at macroexpand time).
(defstructure SchemaHolder
  "Test fixture: a named node that carries one Schema for reader-expansion tests."
  {:schema Schema})

;; ── reader-expanded instances (native malli literals auto-expanded via read-malli) ──

(SchemaHolder port  {:schema [:int {:min 1 :max 65535}]})
(SchemaHolder email {:schema [:string {:re "@"}]})
(SchemaHolder tags  {:schema [:vector :keyword]})
(SchemaHolder addr  {:schema [:map [:street :string] [:zip {:optional true} :string]]})
(SchemaHolder color {:schema [:enum :red :green :blue]})
;; A real named Kind — a ref schema names it by name (its :val/ref leaf).
(Kind Socket)
(SchemaHolder ref-k {:schema Socket})  ; bare symbol -> :ref schema naming the Socket Kind
(SchemaHolder combo {:schema [:or :int :string]})
(SchemaHolder tup   {:schema [:tuple :int :int :string]})

;; ── collection / map schemas over a named Kind ──
(Kind File)
(SchemaHolder lst {:schema [:vector File]})            ; vector of ref(File)
(SchemaHolder rec {:schema [:map [:a [:vector File]]]}) ; map of field a: vector-of-ref(File)

(defn- build []
  (build/vars->cozo [#'port #'email #'tags #'addr #'color #'Socket #'ref-k #'combo #'tup
                    #'File #'lst #'rec]))

;; A ref Schema built INLINE (an `(Schema …)` seq bypasses the reader, so no :ref
;; name is produced) — exercises the no-dangling-ref resolution law.
(SchemaHolder bad {:schema (Schema {:kind "ref"})})

(deftest schemas-are-valid
  (is (empty? (law/check (build))) "no law violations"))

(deftest scalar-constraints-are-datoms
  (let [db (build)]
    (testing "int min/max land as queryable leaves"
      (is (= #{[1 65535]}
             (set (cq/q '[:find ?min ?max :where
                         (is ?s :fukan.common.typing.malli/Schema) [?s :val/kind "int"] [?s :val/min ?min] [?s :val/max ?max]]
                       db)))))
    (testing "the > 60000 query from the spec works"
      (is (= #{[65535]}
             (set (cq/q '[:find ?max :where
                         (is ?s :fukan.common.typing.malli/Schema) [?s :val/kind "int"] [?s :val/max ?max] [(> ?max 60000)]]
                       db)))))
    (testing "regex is a leaf"
      (is (= #{["@"]}
             (set (cq/q '[:find ?re :where (is ?s :fukan.common.typing.malli/Schema) [?s :val/kind "string"] [?s :val/regex ?re]] db)))))))

(deftest collection-element-is-a-ref
  ;; scoped through the `tags` holder so the other [:vector …] fixtures (which also
  ;; produce `vector` schemas) don't pollute the assertion.
  (let [db (build)]
    (is (= #{["keyword"]}
           (set (cq/q '[:find ?ek :where
                       [?h :entity/name "tags"]
                       [?hr :rel/from ?h] [?hr :rel/kind :schema] [?hr :rel/to ?s]
                       (is ?s :fukan.common.typing.malli/Schema) [?s :val/kind "vector"]
                       [?r :rel/from ?s] [?r :rel/kind :of] [?r :rel/to ?e]
                       (is ?e :fukan.common.typing.malli/Schema) [?e :val/kind ?ek]]
                     db))))))

(deftest map-fields-are-queryable
  (let [db (build)]
    (testing "every field key on the addr map (scoped through the `addr` holder)"
      (is (= #{["street"] ["zip"]}
             (set (cq/q '[:find ?k :where
                         [?h :entity/name "addr"]
                         [?hr :rel/from ?h] [?hr :rel/kind :schema] [?hr :rel/to ?s]
                         (is ?s :fukan.common.typing.malli/Schema) [?s :val/kind "map"]
                         [?r :rel/from ?s] [?r :rel/kind :field] [?r :rel/to ?f]
                         (is ?f :fukan.common.typing.malli/SchemaField) [?f :val/key ?k]]
                       db)))))
    (testing "the optional flag is on the field"
      (is (= #{["zip" true]}
             (set (cq/q '[:find ?k ?opt :where
                         (is ?f :fukan.common.typing.malli/SchemaField) [?f :val/key ?k] [?f :val/optional ?opt] [(= ?opt true)]]
                       db)))))))

(deftest enum-choices-are-queryable
  (let [db (build)]
    (is (= #{["red"] ["green"] ["blue"]}
           (set (cq/q '[:find ?c :where
                       (is ?s :fukan.common.typing.malli/Schema) [?s :val/kind "enum"]
                       [?r :rel/from ?s] [?r :rel/kind :choice] [?r :rel/to ?ch]
                       (is ?ch :fukan.common.typing.malli/SchemaChoice) [?ch :val/value ?c]]
                     db))))))

(deftest bare-symbol-is-a-ref
  ;; a bare symbol → a ref schema whose :ref name leaf carries the named Kind's name
  (let [db (build)]
    (is (contains?
          (set (cq/q '[:find ?n :where
                      (is ?s :fukan.common.typing.malli/Schema) [?s :val/kind "ref"] [?s :val/ref ?n]]
                    db))
          ["Socket"]))))

(deftest vector-element-is-a-ref
  ;; [:vector File] → a `vector` schema whose single :of child is a ref naming File
  (let [db (build)]
    (is (= #{["File"]}
           (set (cq/q '[:find ?n :where
                       (is ?v :fukan.common.typing.malli/Schema) [?v :val/kind "vector"]
                       [?r :rel/from ?v] [?r :rel/kind :of] [?r :rel/to ?e]
                       (is ?e :fukan.common.typing.malli/Schema) [?e :val/kind "ref"] [?e :val/ref ?n]]
                     db))))))

(deftest map-with-a-required-vector-field
  ;; [:map [:a [:vector File]]] → a `map` schema with a required field a: vector-of-ref(File)
  (let [db (build)]
    (is (= #{["a" false "File"]}
           (set (cq/q '[:find ?key ?opt ?n :where
                       (is ?m :fukan.common.typing.malli/Schema) [?m :val/kind "map"]
                       [?fr :rel/from ?m] [?fr :rel/kind :field] [?fr :rel/to ?f]
                       (is ?f :fukan.common.typing.malli/SchemaField) [?f :val/key ?key] [?f :val/optional ?opt]
                       [?sr :rel/from ?f] [?sr :rel/kind :schema] [?sr :rel/to ?v]
                       (is ?v :fukan.common.typing.malli/Schema) [?v :val/kind "vector"]
                       [?vr :rel/from ?v] [?vr :rel/kind :of] [?vr :rel/to ?e]
                       (is ?e :fukan.common.typing.malli/Schema) [?e :val/kind "ref"] [?e :val/ref ?n]]
                     db))))))

(deftest or-alternatives-are-ordered-children
  (let [db (build)]
    (is (= #{"int" "string"}
           (set (map first
                     (cq/q '[:find ?k :where
                            (is ?s :fukan.common.typing.malli/Schema) [?s :val/kind "or"]
                            [?r :rel/from ?s] [?r :rel/kind :of] [?r :rel/to ?alt]
                            (is ?alt :fukan.common.typing.malli/Schema) [?alt :val/kind ?k]]
                          db)))))))

(deftest tuple-children-are-ordered-and-not-collapsed
  ;; [:tuple :int :int :string] — order must be preserved (:of is ordered) AND the
  ;; repeated :int must NOT content-collapse: there must be 3 children, not 2.
  (let [db   (build)
        rows (cq/q '[:find ?ord ?k :where
                    (is ?t :fukan.common.typing.malli/Schema) [?t :val/kind "tuple"]
                    [?r :rel/from ?t] [?r :rel/kind :of] [?r :rel/to ?c]
                    [?r :rel/order ?ord] (is ?c :fukan.common.typing.malli/Schema) [?c :val/kind ?k]]
                  db)]
    (is (= ["int" "int" "string"] (map second (sort-by first rows))))))

(deftest ref-without-target-violates-law
  ;; An inline (Schema (kind "ref")) bypasses the reader, so no :ref name is produced;
  ;; the no-dangling-ref resolution law must fire (a ref that resolves to no Kind).
  (let [db (build/vars->cozo [#'bad])]
    (is (seq (law/check db)) "ref schema lacking a :ref name is caught by check")))

(deftest non-malli-shorthands-are-rejected
  ;; The dialect accepts only valid malli structural syntax — the old [X] / {} sugar throws.
  (testing "a vector with a non-keyword head is not a malli schema"
    (is (thrown? clojure.lang.ExceptionInfo (malli/read-malli '[File]))))
  (testing "a map literal is not a malli schema (records are [:map …])"
    (is (thrown? clojure.lang.ExceptionInfo (malli/read-malli {:a :int})))))
