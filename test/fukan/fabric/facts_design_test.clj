(ns fukan.fabric.facts-design-test
  "A design held as FACTS reads as a design authored in a canvas does: what a facts node names by
   id is that node, so its Done-when parts, links, obligations, cancellations and justifications
   take part in the calculus. And code a design itemizes is flagged where the design does not
   account for it."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [fukan.model.extraction :as extraction]
            [fukan.fabric.facts :as facts]
            [fukan.fabric.liveness :as liveness]
            [fukan.fabric.model :as model]
            [fukan.fabric.support :as f]
            [fukan.infra.model]))

;; The code plane is read by the composition's extractor. Another test may register its own into
;; the one slot, so this one installs the composition's for its run and puts back what it found.
(use-fixtures :once
  (fn [t]
    (let [was @@#'extraction/fact-extractor]
      (extraction/register-fact-extractor! @#'fukan.infra.model/extract-project-facts)
      (try (t) (finally (extraction/register-fact-extractor! was))))))

(defn- facts-file [nodes]
  (doto (io/file (System/getProperty "java.io.tmpdir") (str "fabric-design-" (System/nanoTime) ".edn"))
    (spit (pr-str nodes))))

(def ^:private intent
  [{:sort :fukan.fabric.level/Level :id "lv-intent" :doc "What it is for." :slots {:produced-on "intent"}}
   {:sort :fukan.common.vocab.grouping/Grouping :id "goal" :doc "The goal." :slots {:child ["part-1" "part-2"]}}
   {:sort :fukan.common.vocab.grouping/Grouping :id "part-1" :doc "Part one."}
   {:sort :fukan.common.vocab.grouping/Grouping :id "part-2" :doc "Part two."}
   {:sort :fukan.fabric.claim/Claim :id "done-1" :doc "Runs show." :slots {:owner "part-1" :reads ["part-1"] :kind "guarantee" :source "judged"}}
   {:sort :fukan.fabric.claim/Claim :id "done-2" :doc "Runs sort." :slots {:owner "part-2" :reads ["part-2"] :kind "guarantee" :source "judged"}}])

(def ^:private design
  [{:sort :fukan.fabric.level/Level :id "lv-design" :doc "How it is built." :slots {:above "lv-intent" :member ["store"]}}
   {:sort :fukan.common.vocab.grouping/Grouping :id "store" :doc "The store."}
   {:sort :fukan.fabric.claim/Claim :id "keeps" :doc "The store keeps every run." :slots {:owner "store" :reads ["store"] :kind "guarantee" :source "judged"}}
   {:sort :fukan.fabric.realizes/Realizes :id "r-1" :slots {:lower "store" :upper "part-1" :formal true}}
   {:sort :fukan.fabric.realizes/Realizes :id "r-2" :slots {:lower "store" :upper "part-2" :formal true :cancels ["done-2"]}}
   {:sort :fukan.fabric.realizes/Obligation :id "ob-1" :slots {:link "r-1" :claim "done-1"}}
   {:sort :fukan.fabric.justification/Justification :id "j-1" :doc "Keeping every run shows them."
    :slots {:owner "store" :target "ob-1" :premises ["keeps"] :form "fulfilment"}}])

(defn- model [records]
  (f/build [] records (facts/planes {"intent" [(facts-file intent)] "design" [(facts-file design)]})))

(deftest a-design-held-as-facts-meets-what-it-names
  (let [db0  (model [])
        ev   (fn [db id subject & kv] (apply f/evidence db id subject :holds 1 kv))
        recs (fn [db] [(ev db "e1" "keeps" :aspect :form) (ev db "e2" "keeps") (ev db "e3" "j-1")])
        db   (model (recs db0))]
    (testing "a cancelled part reaches the element as no obligation; the other does"
      (is (= #{["r-1" "done-1"]} (f/pairs db0 'obligation))))
    (testing "the justification the facts declare, its target and premise named by id, meets the obligation"
      (is (= #{["r-1" "done-1"]} (f/pairs db0 'due-ob)) "unmet before any evidence")
      (is (= #{["r-1" "done-1"]} (f/pairs db 'live-ob)) "met once the premise and the argument hold"))
    (testing "the part's claim serves nothing below it, yet sits at the top: not irrelevant"
      (is (not-any? #{"done-1" "done-2"} (f/names db 'irrelevant))))
    (testing "the premise serves the obligation"
      (is (contains? (f/names db 'serves) "keeps"))
      (is (= ["r-1⊗done-1"] (:serves (some #(when (= "keeps" (:node %)) %)
                                             (:nodes (liveness/report db {:code? false})))))
          "and the reading names which obligation it serves"))
    (testing "the reading carries each argument: its target, its premises, whether it stands"
      (let [row #(some (fn [n] (when (= "j-1" (:node n)) n)) (:nodes (liveness/report % {:code? false})))]
        (is (= {:target "r-1⊗done-1" :premises ["keeps"] :status :unjudged}
               (select-keys (row db0) [:target :premises :status])))
        (is (= :holds (:status (row db))))))))

(deftest code-a-design-itemizes-but-does-not-account-for-is-flagged
  (let [dir  (doto (io/file (System/getProperty "java.io.tmpdir") (str "fabric-code-" (System/nanoTime))) .mkdirs)
        src  (io/file dir "src")
        _    (io/make-parents (io/file src "shop" "x"))
        _    (spit (io/file src "shop" "store.clj")
                   "(ns shop.store)\n(defn- keep? [r] (:id r))\n(defn runs [db] (filter keep? db))\n(defn add [db r] (conj db r))\n(defn clear [db] [])\n")
        dsg  (facts-file [{:sort :fukan.common.vocab.grouping/Grouping :id "store-runs" :doc "runs."}
                          {:sort :fukan.common.vocab.grouping/Grouping :id "store-add" :doc "add."}
                          {:sort :fukan.fabric.realizes/Realizes :id "x-runs" :slots {:lower "shop.store/runs" :upper "store-runs"}}
                          {:sort :fukan.fabric.realizes/Realizes :id "x-add" :slots {:lower "shop.store/add" :upper "store-add"}}
                          {:sort :fukan.fabric.claim/Claim :id "runs-ids" :doc "runs returns only runs with an id."
                           :slots {:owner "store-runs" :reads ["store-runs"] :kind "guarantee" :source "judged"}}])
        ldg  (doto (io/file dir "ledger.edn") (spit ""))
        rep  (liveness/report (model/build {:spec-dirs ["no-canvas-here"] :src (str src) :ledger [(str ldg)]
                                               :facts {"design" [(str dsg)]}})
                              {:code? true})]
    (is (= ["shop.store/clear"] (get-in rep [:flags :unaccounted]))
        "the public function no operation names; never the private one, nor those the design names")
    (is (= {"shop.store/add" ["store-add"] "shop.store/runs" ["store-runs"]} (:realized rep))
        "the reading says which element each piece of code realizes")
    (let [row (some #(when (= "runs-ids" (:node %)) %) (:nodes rep))]
      (is (= ["shop.store/keep?" "shop.store/runs" "store-runs"] (:footprint row))
          "a claim's footprint: the element it reads, the function realizing it and the private one that calls")
      (is (every? (:digests rep) (:footprint row)) "each traced at the reading's digest"))
    (testing "the code read as chosen files rather than a root answers the same"
      (spit (io/file src "shop" "other.clj") "(ns shop.other)\n(defn unrelated [] 1)\n")
      (let [rep2 (liveness/report (model/build {:spec-dirs ["no-canvas-here"]
                                                   :src (str (io/file src "shop" "store.clj"))
                                                   :ledger [(str ldg)] :facts {"design" [(str dsg)]}})
                                  {:code? true})]
        (is (= ["shop.store/clear"] (get-in rep2 [:flags :unaccounted])))
        (is (not-any? #(= "shop.other/unrelated" %) (keys (:digests rep2))) "nothing outside the files is read")))))

(deftest a-body-edit-moves-what-it-edits-and-not-its-namespace
  (let [dir  (doto (io/file (System/getProperty "java.io.tmpdir") (str "fabric-ns-" (System/nanoTime))) .mkdirs)
        src  (io/file dir "src")
        file (io/file src "shop" "store.clj")
        _    (io/make-parents file)
        text (fn [add-body requires]
               (str "(ns shop.store" requires ")\n(defn- keep? [r] (:id r))\n(defn runs [db] (filter keep? db))\n"
                    "(defn add [db r] " add-body ")\n(def limit 10)\n"))
        dsg  (facts-file [{:sort :fukan.common.vocab.grouping/Grouping :id "store" :doc "The store."}
                          {:sort :fukan.common.vocab.grouping/Grouping :id "store-runs" :doc "runs."}
                          {:sort :fukan.fabric.realizes/Realizes :id "x-ns" :slots {:lower "shop.store" :upper "store"}}
                          {:sort :fukan.fabric.realizes/Realizes :id "x-runs" :slots {:lower "shop.store/runs" :upper "store-runs"}}
                          {:sort :fukan.fabric.claim/Claim :id "store-keeps" :doc "The store keeps every run."
                           :slots {:owner "store" :reads ["store"] :kind "guarantee" :source "judged"}}
                          {:sort :fukan.fabric.claim/Claim :id "runs-ids" :doc "runs returns only runs with an id."
                           :slots {:owner "store-runs" :reads ["store-runs"] :kind "guarantee" :source "judged"}}])
        ldg  (doto (io/file dir "ledger.edn") (spit ""))
        read (fn [t]
               (spit file t)
               (let [rep (liveness/report (model/build {:spec-dirs ["no-canvas-here"] :src (str src)
                                                           :ledger [(str ldg)] :facts {"design" [(str dsg)]}})
                                          {:code? true})
                     fp  (fn [c] (:footprint (some #(when (= c (:node %)) %) (:nodes rep))))]
                 {:digests (:digests rep) :fp {"store-keeps" (fp "store-keeps") "runs-ids" (fp "runs-ids")}}))
        moved (fn [a b claim] (set (filter #(not= (get-in a [:digests %]) (get-in b [:digests %]))
                                           (get-in b [:fp claim]))))
        before (read (text "(conj db r)" ""))]
    (is (contains? (set (get-in before [:fp "store-keeps"])) "shop.store")
        "a claim reading the namespace's element traces the namespace itself")
    (testing "editing one function's body moves that function, not its namespace"
      (let [after (read (text "(conj (vec db) r)" ""))]
        (is (= #{"shop.store/add"} (moved before after "store-keeps")))
        (is (= #{} (moved before after "runs-ids")) "and nothing a claim not reading it traces")))
    (testing "what the namespace requires, or holds outside every function, moves it"
      (is (= #{"shop.store"} (moved before (read (text "(conj db r)" " (:require [clojure.string :as str])")) "store-keeps")))
      (is (= #{"shop.store"} (moved before (read (str/replace (text "(conj db r)" "") "limit 10" "limit 11")) "store-keeps"))))))

(def ^:private board
  "Two namespaces whose code is reached in every way a namespace has of its own: `shop.board`'s
   private functions through a value, a handler table behind it, a registration at load, its own
   multimethod's method and a method for `shop.store`'s — and one, `idle`, by nothing."
  {"shop/store.clj" (str "(ns shop.store)\n(defn- hidden [x] x)\n(def shown (hidden 1))\n"
                         "(defmulti save :kind)\n")
   "shop/board.clj" (str "(ns shop.board (:require [shop.store :as store]))\n"
                         "(defn- label [r] (:name r))\n"
                         "(defn- row [r] [:li (label r)])\n"
                         "(def card {:render row})\n"
                         "(def screens {:card card})\n"
                         "(defn page [k] (get screens k))\n"
                         "(defn- on-load [k] k)\n"
                         "(add-watch (atom nil) :board (fn [& _] (on-load :a)))\n"
                         "(defmulti step (fn [e] (:kind e)))\n"
                         "(defn- opened [e] (assoc e :open true))\n"
                         "(defmethod step :open [e] (opened e))\n"
                         "(defn- stored [r] r)\n"
                         "(defmethod store/save :card [r] (stored r))\n"
                         "(defn- idle [x] x)\n"
                         "(defn title [] (store/save {:kind :card}))\n")})

(defn- read-board
  "The reading of `files` (`{path text}`) under a design of `shop.board`, its `step`, `title` and
   `page`, each with one claim reading it, and with claims that read code themselves —
   `namespace-holds` the namespace `shop.board`, `store-holds` `shop.store`, `function-holds` the
   function `shop.board/step` — over the ledger `records`:
   `{:digests :before (`:digests-with-doc`) :held #{claim whose newest valid verdict holds} :fp {claim footprint} :stake (fn [id…] claims)}`."
  [files & [records]]
  (let [dir (doto (io/file (System/getProperty "java.io.tmpdir") (str "fabric-board-" (System/nanoTime))) .mkdirs)
        src (io/file dir "src")
        _   (doseq [[p t] files] (let [f (io/file src p)] (io/make-parents f) (spit f t)))
        el  (fn [id code] [{:sort :fukan.common.vocab.grouping/Grouping :id id :doc (str id ".")}
                           {:sort :fukan.fabric.realizes/Realizes :id (str "x-" id) :slots {:lower code :upper id}}
                           {:sort :fukan.fabric.claim/Claim :id (str id "-holds") :doc (str id " holds.")
                            :slots {:owner id :reads [id] :kind "guarantee" :source "judged"}}])
        dsg (facts-file (vec (concat (el "board" "shop.board") (el "step" "shop.board/step")
                                     (el "title" "shop.board/title") (el "page" "shop.board/page")
                                     ;; owned by an element no code realizes, so only what they read
                                     ;; can put them at stake
                                     [{:sort :fukan.common.vocab.grouping/Grouping :id "rules" :doc "The rules."}]
                                     (for [[c code] [["namespace-holds" "shop.board"] ["store-holds" "shop.store"]
                                                     ["function-holds" "shop.board/step"]]]
                                       {:sort :fukan.fabric.claim/Claim :id c :doc (str c ".")
                                        :slots {:owner "rules" :reads [code] :kind "guarantee" :source "judged"}}))))
        ldg (doto (io/file dir "ledger.edn") (spit (str/join "\n" (map pr-str records))))
        db  (model/build {:spec-dirs ["no-canvas-here"] :src (str src) :ledger [(str ldg)]
                             :facts {"design" [(str dsg)]}})
        rep (liveness/report db {:code? true})]
    {:digests (:digests rep)
     :before  (:digests-with-doc rep)
     :held    (f/names db :holds)
     :fp      (into {} (keep (fn [n] (when (:footprint n) [(:node n) (set (:footprint n))]))) (:nodes rep))
     :stake   (fn [& ids] (set (map :claim (:claims (liveness/at-stake db (vec ids))))))}))

(deftest a-footprint-follows-what-a-namespace-s-own-forms-name
  (let [{:keys [digests fp stake]} (read-board board)
        board-fp (fp "board-holds")
        edited   (fn [from to] (read-board (update board "shop/board.clj" str/replace from to)))
        moved    (fn [claim after] (set (filter #(not= (get digests %) (get-in after [:digests %]))
                                                (fp claim))))]
    (testing "a private function named only by a value, and those it calls"
      (is (every? board-fp ["shop.board/row" "shop.board/label"]))
      (is (= #{"shop.board/label"} (moved "board-holds" (edited "(:name r)" "(:title r)")))
          "so its code changing moves what a judgement of the namespace traced"))
    (testing "one named only by a form run at load"
      (is (contains? board-fp "shop.board/on-load")))
    (testing "one named only by a method, of this namespace's multimethod or of another's"
      (is (contains? board-fp "shop.board/opened"))
      (is (contains? board-fp "shop.board/stored")))
    (testing "one a function reaches only through a value it reads, here a value read by that value"
      (is (= #{"page" "shop.board/page" "shop.board/row" "shop.board/label"} (fp "page-holds")))
      (is (= #{"shop.board/label"} (moved "page-holds" (edited "(:name r)" "(:title r)")))))
    (testing "a multimethod is read with the methods its own namespace writes for it"
      (is (contains? (fp "step-holds") "shop.board/opened"))
      (is (= #{"shop.board/step"} (moved "step-holds" (edited "(opened e)" "(opened (dissoc e :x))")))
          "a method's body is its multimethod's text"))
    (testing "a method of another namespace's multimethod is its own namespace's text"
      (is (= #{"shop.board"} (moved "board-holds" (edited "(stored r)" "(stored (dissoc r :x))")))))
    (testing "and changed code puts at stake the claims whose footprint holds it"
      (is (contains? (stake "shop.board/label") "board-holds"))
      (is (contains? (stake "shop.board/label") "page-holds"))
      (is (contains? (stake "shop.board/opened") "step-holds"))
      (is (not (contains? (stake "shop.board/label") "step-holds"))))))

(deftest a-footprint-stays-within-what-the-element-s-own-code-reaches
  (let [{:keys [fp]} (read-board board)]
    (is (= #{"board" "shop.board" "shop.board/title" "shop.board/step" "shop.board/page" "shop.board/row" "shop.board/label"
             "shop.board/on-load" "shop.board/opened" "shop.board/stored"}
           (fp "board-holds"))
        "never the private function nothing names, nor anything of the namespace it requires")
    (is (= #{"title" "shop.board/title"} (fp "title-holds"))
        "a claim on one function reads neither its namespace's own forms nor the public one it calls")
    (is (= #{"step" "shop.board/step" "shop.board/opened"} (fp "step-holds")))))

(deftest a-claim-that-reads-code-itself-is-judged-over-all-of-it
  (let [was     (read-board board)
        {:keys [fp stake]} was
        verdict (fn [claim] {:id (str "v-" claim) :subject claim :aspect :truth :verdict :holds :by "test" :at (f/at 1)
                             :trace (vec (for [i (sort (conj (fp claim) claim))] [i (get-in was [:digests i])]))})
        records (mapv verdict ["namespace-holds" "store-holds" "function-holds"])
        after   (fn [file from to] (:held (read-board (update board file str/replace from to) records)))
        all     #{"namespace-holds" "store-holds" "function-holds"}]
    (testing "a namespace stands for every function it holds, one nothing names too"
      (is (= (set (map #(str "shop.board" %) ["" "/label" "/row" "/page" "/on-load" "/step" "/opened" "/stored" "/idle" "/title"]))
             (fp "namespace-holds"))
          "and for nothing of the namespace it requires")
      (is (= #{"shop.store" "shop.store/hidden" "shop.store/save"} (fp "store-holds"))))
    (testing "a function, for itself and the private code it reaches"
      (is (= #{"shop.board/step" "shop.board/opened"} (fp "function-holds"))))
    (testing "a verdict that it holds stands while its code does"
      (is (every? (after "shop/store.clj" "none" "none") all)))
    (testing "and lapses when the body of a function in the namespace changes, public or private"
      (is (= #{"store-holds" "function-holds"} (after "shop/board.clj" "(get screens k)" "(get screens k :none)")))
      (is (= #{"store-holds" "function-holds"} (after "shop/board.clj" "(defn- idle [x] x)" "(defn- idle [x] [x])"))))
    (testing "not when one in another namespace does"
      (is (= #{"namespace-holds" "function-holds"} (after "shop/store.clj" "(defn- hidden [x] x)" "(defn- hidden [x] [x])"))))
    (testing "and changed code puts at stake the claims that read it"
      (is (every? (stake "shop.board/opened") ["namespace-holds" "function-holds"]))
      (is (not (contains? (stake "shop.board/idle") "function-holds")))
      (is (not (contains? (stake "shop.board/idle") "store-holds"))))))

(defn- paged
  "`shop.board` whose `page` reads `limit` through another value, and `other` not at all."
  [limit other]
  {"shop/board.clj" (str "(ns shop.board)\n(def ^:private limit " limit ")\n"
                         "(def bounds {:max limit})\n(def other " other ")\n"
                         "(defn page [n] (< n (:max bounds)))\n"
                         "(defn step [n] (inc n))\n(defn title [] \"t\")\n")})

(deftest a-function-is-read-with-the-values-it-reads
  (let [d     (fn [r i] (get-in r [:digests i]))
        was   (read-board (paged 10 1))
        limit (read-board (paged 20 1))
        other (read-board (paged 10 2))]
    (is (not= (d was "shop.board/page") (d limit "shop.board/page"))
        "a value it reads, through another value, is part of what a function does")
    (is (= (d was "shop.board/step") (d limit "shop.board/step")) "and of no function that does not read it")
    (is (= (d was "shop.board/page") (d other "shop.board/page")) "nor is a value it does not read")))

(deftest a-verdict-from-before-values-counted-stays-valid
  (let [was     (read-board (paged 10 1))
        before  (:before was)
        verdict (fn [digests] {:id "v" :subject "page-holds" :aspect :truth :verdict :holds :by "test" :at (f/at 1)
                               :trace (vec (for [i (sort (conj (get-in was [:fp "page-holds"]) "page-holds"))]
                                             [i (digests i)]))})
        old     (verdict #(or (before %) (get-in was [:digests %])))
        new     (verdict (:digests was))
        held?   (fn [files record] (contains? (:held (read-board files [record])) "page-holds"))]
    (is (some? (before "shop.board/page")) "a function that reads a value keeps the digest it had without it")
    (is (nil? (before "shop.board/step")) "one that reads none has the one digest")
    (testing "a verdict traced at the digest without the values is current"
      (is (held? (paged 10 1) old))
      (is (held? (paged 20 1) old) "and stays so when a value changes: it never read one"))
    (testing "and lapses when the function itself changes"
      (is (not (held? (update (paged 10 1) "shop/board.clj" str/replace "(< n" "(<= n") old))))
    (testing "a verdict written now is traced at the values too, and lapses when one changes"
      (is (held? (paged 10 1) new))
      (is (held? (paged 10 2) new))
      (is (not (held? (paged 20 1) new))))))

(deftest changed-code-puts-at-stake-what-it-realizes
  (let [dir  (doto (io/file (System/getProperty "java.io.tmpdir") (str "fabric-stake-" (System/nanoTime))) .mkdirs)
        src  (io/file dir "src")
        _    (io/make-parents (io/file src "shop" "x"))
        _    (spit (io/file src "shop" "store.clj")
                   "(ns shop.store)\n(defn- keep? [r] (:id r))\n(defn runs [db] (filter keep? db))\n(defn add [db r] (conj db r))\n(defn clear [db] [])\n")
        dsg  (facts-file [{:sort :fukan.common.vocab.grouping/Grouping :id "store" :doc "The store."
                           :slots {:child ["store-runs" "store-add"]}}
                          {:sort :fukan.common.vocab.grouping/Grouping :id "store-runs" :doc "runs."}
                          {:sort :fukan.common.vocab.grouping/Grouping :id "store-add" :doc "add."}
                          {:sort :fukan.fabric.realizes/Realizes :id "x-ns" :slots {:lower "shop.store" :upper "store"}}
                          {:sort :fukan.fabric.realizes/Realizes :id "x-runs" :slots {:lower "shop.store/runs" :upper "store-runs"}}
                          {:sort :fukan.fabric.realizes/Realizes :id "x-add" :slots {:lower "shop.store/add" :upper "store-add"}}
                          {:sort :fukan.fabric.claim/Claim :id "runs-ids" :doc "runs returns only runs with an id."
                           :slots {:owner "store-runs" :reads ["store-runs"] :kind "guarantee" :source "judged"}}
                          {:sort :fukan.fabric.claim/Claim :id "add-keeps" :doc "add keeps the run it is given."
                           :slots {:owner "store-add" :reads ["store-add"] :kind "guarantee" :source "judged"}}
                          {:sort :fukan.fabric.claim/Claim :id "store-keeps" :doc "The store keeps every run."
                           :slots {:owner "store" :reads ["store"] :kind "guarantee" :source "judged"}}])
        ldg  (doto (io/file dir "ledger.edn") (spit ""))
        db   (model/build {:spec-dirs ["no-canvas-here"] :src (str src) :ledger [(str ldg)]
                              :facts {"design" [(str dsg)]}})
        stake (fn [& ids] (liveness/at-stake db (vec ids)))
        claims (fn [r] (set (map :claim (:claims r))))]
    (testing "a changed function touches the element it realizes; the claim reading the whole that holds it is at stake"
      (let [r (stake "shop.store/add")]
        (is (= ["shop.store/add" "store" "store-add"] (:touched r))
            "the function, the operation it realizes, and the element its namespace realizes")
        (is (= #{"add-keeps" "store-keeps"} (claims r)) "never the claim about the other operation")))
    (testing "a changed private function touches what its callers realize"
      (is (= #{"runs-ids" "store-keeps"} (claims (stake "shop.store/keep?")))))
    (testing "a public function realizing nothing touches what its namespace realizes"
      (is (= #{"store-keeps"} (claims (stake "shop.store/clear")))))))
