(ns fukan.common.extraction.observational-effect-test
  "`^:observational` exempts a monitoring function's OWN recording effects (`:io`, `:state`) and
   nothing wider: its callers keep their own effects, it keeps its other effects, and what it calls
   stays an edge its callers reach through."
  (:require [clojure.test :refer [deftest is]]
            [fukan.cozo.build :as build]
            [fukan.cozo.query :as cq]
            [fukan.common.extraction.core :as tc]))

(def ^:private db
  (delay (build/model->cozo [] (tc/extract-roots ["test/fixtures/observational/monitor.clj"]))))

(def ^:private fn-tag :fukan.common.extraction.clojure.operation/Fn)

(defn- effects
  "`{fn-name #{effect-name …}}` for every extracted function that performs any effect."
  []
  (reduce (fn [m [f e]] (update m f (fnil conj #{}) e))
          {}
          (cq/q '[:find ?fn ?en
                  :in $ ?tag
                  :where [?f :structure/of ?tag] [?f :entity/name ?fn]
                         [?r :rel/from ?f] [?r :rel/kind :performs] [?r :rel/to ?e]
                         (is ?e :fukan.common.vocab.code.effect/Effect) [?e :val/name ?en]]
                @db fn-tag)))

(defn- calls?
  [from to]
  (seq (cq/q '[:find ?r
               :in $ ?tag ?a ?b
               :where [?f :structure/of ?tag] [?f :entity/name ?a]
                      [?g :structure/of ?tag] [?g :entity/name ?b]
                      [?r :rel/from ?f] [?r :rel/kind :calls] [?r :rel/to ?g]]
             @db fn-tag from to)))

(deftest the-monitor-itself-answers-for-no-recording-effect
  (let [effs (effects)]
    (is (nil? (get effs "note!")) "its swap! is not counted")
    (is (nil? (get effs "note-to-disk!")) "nor a private monitor's spit")
    (is (= #{"throws"} (get effs "strict-note!")) "a monitor that throws still throws")))

(deftest a-callers-own-effects-are-its-own
  (let [effs (effects)]
    (is (nil? (get effs "only-notes")) "calling a monitor adds nothing")
    (is (= #{"state"} (get effs "notes-and-caches!"))
        "a caller of a monitor keeps the swap! it writes itself")))

(deftest what-a-monitor-calls-is-still-reached-through-it
  (is (= #{"state"} (get (effects) "evict!")))
  (is (calls? "note-and-evict!" "evict!")
      "the calls edge stays, so evict!'s :state reaches note-and-evict!'s callers"))

(deftest the-marker-is-a-fact-on-the-function
  (is (= #{"note!" "note-to-disk!" "strict-note!" "note-and-evict!"}
         (set (cq/q '[:find [?n ...] :in $ ?tag
                      :where [?f :structure/of ?tag] [?f :entity/name ?n] [?f :val/observational true]]
                    @db fn-tag)))))
