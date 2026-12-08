(ns fukan.fabric.carry-test
  "CARRYING on digests: a verdict is reused until something in its trace moves.

   - Rewording one claim invalidates exactly the evidence whose trace holds it; what it supports
     becomes due THROUGH it, with the reworded claim as the root cause.
   - An acceptance lapses when what it accepted is reworded.
   - Changing one function's body invalidates exactly the evidence whose trace holds that function.

   The justification's own verdict traces the justification and its target, not its premises — a
   judge of the argument reads the argument. Were the premises in it, rewording a premise would
   unseat the argument as well, and the target would be a root cause of its own rather than a
   consequence of the premise."
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [fukan.common.extraction.core :as xc]
            [fukan.fabric.support :as f]
            [fukan.fabric.carry-model :as cm]))

(def ^:private nss '[fukan.fabric.carry-model])

(defn- i [sym] (f/id (ns-resolve 'fukan.fabric.carry-model sym)))

(defn- reworded
  "Call `thunk` with the claim var `sym` reworded to `text`, restoring it after."
  [sym text thunk]
  (let [v   (ns-resolve 'fukan.fabric.carry-model sym)
        old @v]
    (try (alter-var-root v assoc :doc text) (thunk)
         (finally (alter-var-root v (constantly old))))))

(defn- ledger [db]
  (let [ev #(f/evidence db %1 (i %2) :holds 10 :trace %3)]
    [(ev "e-goal" 'goal-met [])
     (ev "e-part" 'part-holds [])
     (ev "e-aside" 'aside-holds [])
     (ev "e-j" 'j-whole [[(i 'whole-holds) (f/digest db (i 'whole-holds))]])
     {:id "a-assumes" :of (i 'part-assumes) :read (f/digest db (i 'part-assumes)) :by "test" :at (f/at 10)}]))

(deftest rewording-a-claim
  (let [records (ledger (f/build nss []))
        before  (f/build nss records)]
    (testing "before: everything stands"
      (is (= #{"goal-met" "part-holds" "whole-holds" "aside-holds" "part-assumes"} (f/names before :live)))
      (is (= #{"e-goal" "e-part" "e-aside" "e-j"} (f/names before :valid))))
    (reworded 'part-holds "The part keeps every record it is given."
      (fn []
        (let [after (f/build nss records)]
          (testing "exactly the evidence tracing the reworded claim is invalid"
            (is (= #{"e-goal" "e-aside" "e-j"} (f/names after :valid))))
          (testing "what it supports is due through it: the whole's guarantee is a consequence, waiting
                    on its premise, and the reworded claim is the one root cause"
            (is (= #{"goal-met" "aside-holds" "part-assumes"} (f/names after :live)))
            (is (= #{"part-holds" "whole-holds"} (f/names after :due)))
            (is (= #{"part-holds"} (f/names after :rootcause)))
            (is (= #{"whole-holds"} (f/names after :waiting)))))))))

(deftest an-acceptance-lapses-on-rewording
  (let [records (ledger (f/build nss []))]
    (is (contains? (f/names (f/build nss records) :accepted) "part-assumes"))
    (reworded 'part-assumes "Records arrive in order, mostly."
      (fn []
        (let [after (f/build nss records)]
          (is (not (contains? (f/names after :accepted) "part-assumes")))
          (is (contains? (f/names after :rootcause) "part-assumes")))))))

(defn- code-plane [dir] {"code" (:roots (xc/extract-roots [(str dir)]))})

(defn- write-demo! [dir f-body]
  (let [file (io/file dir "demo" "core.clj")]
    (io/make-parents file)
    (spit file (str "(ns demo.core)\n(defn f [x] " f-body ")\n(defn g [x] (dec x))\n"))))

(deftest changing-a-function-body
  (let [dir (doto (io/file (System/getProperty "java.io.tmpdir") (str "fabric-carry-" (System/nanoTime)))
              (.mkdirs))]
    (write-demo! dir "(inc x)")
    (let [db0     (f/build nss [] (code-plane dir))
          ev      (fn [id fname]
                    (f/evidence db0 id (i 'code-correct) :holds 10
                                :trace [[(str "demo.core/" fname) (f/digest db0 (str "demo.core/" fname))]]))
          records [(ev "e-reads-f" "f") (ev "e-reads-g" "g")]]
      (testing "before: both verdicts stand, and the claim reads two nodes of the code plane"
        (is (= #{"e-reads-f" "e-reads-g"} (f/names (f/build nss records (code-plane dir)) :valid))))
      (write-demo! dir "(+ x 1)")
      (testing "after f's body changes: exactly the evidence tracing f is invalid"
        (is (= #{"e-reads-g"} (f/names (f/build nss records (code-plane dir)) :valid)))))))
