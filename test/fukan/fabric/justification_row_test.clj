(ns fukan.fabric.justification-row-test
  "A justification row says whether its own evidence fails: `:failed`, beside the `:status` that
   says whether a rebuttal is open at it. A claim's row is untouched by it."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.fabric.liveness :as liveness]
            [fukan.fabric.support :as f]))

(def ^:private model-ns 'fukan.fabric.justification-row-test.model)

(defn- model! []
  (remove-ns model-ns)
  (binding [*ns* (create-ns model-ns)]
    (refer-clojure)
    (require '[fukan.common.vocab.grouping :refer [Grouping]]
             '[fukan.fabric.level :refer [Level]]
             '[fukan.fabric.claim :refer [Claim]]
             '[fukan.fabric.realizes :refer [Realizes]]
             '[fukan.fabric.justification :refer [Justification]])
    (doseq [form '[(Grouping sys "The system.")
                   (Grouping unit "A unit.")
                   (Level intent "Intent." {:member [sys]})
                   (Level design "Design." {:above intent :member [unit]})
                   (Realizes r "Serves." {:lower unit :upper sys})
                   (Claim base "The base holds." {:owner unit :reads [unit] :kind "guarantee" :source "judged"})
                   (Claim refuted-c "Refuted's target." {:owner unit :reads [unit] :kind "guarantee" :source "judged"})
                   (Claim challenged-c "Challenged's target." {:owner unit :reads [unit] :kind "guarantee" :source "judged"})
                   (Claim failing-c "Failing's target." {:owner unit :reads [unit] :kind "guarantee" :source "judged"})
                   (Claim plain "A plain guarantee whose evidence fails." {:owner unit :reads [unit] :kind "guarantee" :source "judged"})
                   (Justification refuted "From the base, refuted." {:owner unit :target refuted-c :premises [base] :form "composition"})
                   (Justification challenged "From the base, challenged." {:owner unit :target challenged-c :premises [base] :form "composition"})
                   (Justification failing "From the base, failing." {:owner unit :target failing-c :premises [base] :form "composition"})]]
      (eval form)))
  [model-ns])

(deftest a-justification-row-tells-refuted-from-challenged
  (let [nss  (model!)
        i    #(str model-ns "/" %)
        db0  (f/build nss [])
        reb  (fn [id aim t] {:id id :aim (i aim) :against :truth :by "test" :at (f/at t) :text "No."})
        ev   (fn [db id subj verdict t] (f/evidence db id subj verdict t))
        led  [(reb "r-refuted" "refuted" 20) (reb "r-challenged" "challenged" 20)
              (ev db0 "e-base" (i "base") :holds 10)
              (ev db0 "e-refuted" (i "refuted") :fails 30)
              (ev db0 "e-challenged" (i "challenged") :holds 10)
              (ev db0 "e-failing" (i "failing") :fails 10)
              (ev db0 "e-plain" (i "plain") :fails 10)]
        r    (liveness/report (f/build nss led) {:code? false})
        row  (fn [nm] (first (filter #(= (i nm) (:node %)) (:nodes r))))]
    (testing "rebutted and its evidence fails: refuted"
      (is (= {:status :rebutted :failed true} (select-keys (row "refuted") [:status :failed]))))
    (testing "rebutted and its evidence holds: challenged, not refuted"
      (is (= :rebutted (:status (row "challenged"))))
      (is (not (contains? (row "challenged") :failed))))
    (testing "not rebutted, its evidence fails"
      (is (= {:status :unjudged :failed true} (select-keys (row "failing") [:status :failed]))))
    (testing "a guarantee's row carries no such key: its failure is in `:why`"
      (is (not (contains? (row "plain") :failed)))
      (is (= [{:because :failed}] (:why (row "plain")))))))
