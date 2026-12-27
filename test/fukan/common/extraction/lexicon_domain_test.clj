(ns fukan.common.extraction.lexicon-domain-test
  "A Lexicon DOMAIN read from source (`fukan.common.extraction.lexicon.domain`) over two fixture
   projects: `test/fixtures/lexicon_domain/good`, a library lending copies and holding them, whose
   domain breaks no law; and `…/broken`, the same with one break planted per domain law, each
   marked `;; PLANTED` where it is."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [fukan.common.extraction.core :as tc]
            [fukan.common.extraction.lexicon :as lx]
            [fukan.common.extraction.lexicon.decider :as decider]
            [fukan.common.extraction.lexicon.domain :as domain]
            [fukan.cozo.build :as build]
            [fukan.cozo.db :as db]
            [fukan.cozo.law :as law]))

(def ^:private good "test/fixtures/lexicon_domain/good")
(def ^:private broken "test/fixtures/lexicon_domain/broken")

(def ^:private code (memoize (fn [root] (:roots (tc/extract-roots [root])))))
(def ^:private roots (memoize (fn [root] (:roots (domain/extract-roots [root] (code root))))))

(def ^:private lexicon-decls (memoize (fn [root] (lx/read-declarations [root]))))

(defn- node [root id] (some (fn [[i iv]] (when (= id i) iv)) (roots root)))

(defn- clause [root id rk]
  (mapv :id (:targets (some #(when (= rk (:rk %)) %) (:clauses (node root id))))))

(defn- with-model
  "`f` of the fixture's Clojure facts and domain facts on one graph, as the composition root
   builds them."
  [root f]
  (let [cdb (build/model->cozo [] {:planes {"code" (code root) "domain" (roots root)}})]
    (try (f cdb) (finally (db/close cdb)))))

(def ^:private domain-laws
  [:domain/word-unresolved :domain/edge-unenacted :domain/state-without-exit
   :domain/requirement-unused :domain/obligation-undischargeable :domain/multiplicity-ill-formed
   :domain/command-unrealized])

(defn- clause* [rs id rk]
  (mapv :id (:targets (some #(when (= rk (:rk %)) %) (:clauses (rs id))))))

(deftest a-project-declaring-no-domain-gets-the-vocabulary-alone
  (is (= (:roots (lx/extract-roots ["test/fixtures/lexicon"]))
         (:roots (domain/extract-roots ["test/fixtures/lexicon"])))))

(deftest the-vocabulary-carries-lifecycles-and-multiplicities
  (testing "a lifecycle's states are the values it names, each initial or terminal or neither"
    (is (= ["state:copy/status=:lent" "state:copy/status=:lost" "state:copy/status=:shelved"]
           (sort (clause good ":copy/status" :state))))
    (is (= {:val/initial true :val/terminal false} (:scalars (node good "state:copy/status=:shelved"))))
    (is (= {:val/initial false :val/terminal true} (:scalars (node good "state:copy/status=:lost")))))
  (testing "and its edges, from a state to a state"
    (is (= 4 (count (clause good ":copy/status" :edge))))
    (is (= ["state:copy/status=:shelved"] (clause good "edge:copy/status::shelved->:lent" :edge-from)))
    (is (= ["state:copy/status=:lent"] (clause good "edge:copy/status::shelved->:lent" :edge-to))))
  (testing "a reference to many is `refs`, and carries its multiplicity as written"
    (is (= {:val/kind "refs" :val/card-min "1" :val/card-max "n" :val/inverse-min "0" :val/inverse-max "1"}
           (:scalars (node good ":hold/copies"))))
    (is (= [":copy"] (clause good ":hold/copies" :refers-to)))))

(deftest a-domain-is-read-from-its-declarations
  (testing "one Domain, its clock an attribute of the vocabulary"
    (is (= [":library/now"] (clause good "domain:lending.domain/domain" :domain-clock))))
  (testing "an action: who takes it, what it requires, writes and moves, the command it enacts"
    (let [lend (node good "action:copy/lend")]
      (is (= {:val/enacts "lend"} (:scalars lend)))
      (is (= ["actor:librarian"] (clause good "action:copy/lend" :by-actor)))
      (is (= ["requirement:copy/lendable"] (clause good "action:copy/lend" :requires)))
      (is (= [":copy/borrower" ":copy/status"] (clause good "action:copy/lend" :writes-attribute)))
      (is (= ["edge:copy/status::shelved->:lent"] (clause good "action:copy/lend" :moves)))
      (is (= [":copy"] (clause good "action:copy/lend" :behaviour-of)))))
  (testing "a set of actors, and a move from a set of states"
    (is (= ["actor:librarian" "actor:patron"] (clause good "action:copy/return" :by-actor)))
    (is (= ["edge:hold/status::ready->:cancelled" "edge:hold/status::waiting->:cancelled"]
           (clause good "action:hold/cancel" :moves))))
  (testing "named outcomes, each moving along its own edge and calling its own query"
    (is (= ["outcome:copy/report-lost#0" "outcome:copy/report-lost#1"] (clause good "action:copy/report-lost" :outcome)))
    (is (= ["edge:copy/status::lent->:lost"] (clause good "outcome:copy/report-lost#1" :moves)))
    (is (= ["query:copy/lent-to"] (clause good "outcome:copy/report-lost#1" :calls-query))))
  (testing "a requirement group stands for its members"
    (is (= ["requirement:copy/on-the-shelf"] (clause good "requirement:copy/lendable" :groups))))
  (testing "a consequence listens to the state it waits for, and moves as an action does"
    (is (= ["state:copy/status=:shelved"] (clause good "consequence:hold/a-returned-copy-readies-a-hold" :listens-to)))
    (is (= ["edge:hold/status::waiting->:ready"] (clause good "consequence:hold/a-returned-copy-readies-a-hold" :moves))))
  (testing "a state is a lifecycle's value, false as much as any other"
    (is (= ["state:patron/barred?=false"] (clause good "consequence:patron/a-lifted-bar-warns" :listens-to)))
    (is (= [":patron/warned?"] (clause good "consequence:patron/a-lifted-bar-warns" :writes-attribute))))
  (testing "an obligation: its actor and the actions that discharge it"
    (is (= ["actor:patron"] (clause good "obligation:copy/owes-returning" :owed-by)))
    (is (= ["action:copy/return"] (clause good "obligation:copy/owes-returning" :owes))))
  (testing "an invariant: what it is about, what it reads, the system's name for its breach"
    (is (= [":copy"] (clause good "invariant:copy/lent-iff-borrowed" :about-entity)))
    (is (= [":copy/borrower" ":copy/status"] (clause good "invariant:copy/lent-iff-borrowed" :reads-attribute)))
    (is (= {:val/system "borrower-without-loan"} (:scalars (node good "invariant:copy/lent-iff-borrowed")))))
  (testing "an actor: the views it sees, the actions it promises something of"
    (is (= ["view:reader/hold"] (clause good "actor:patron" :sees)))
    (is (= ["action:copy/return"] (clause good "actor:patron" :assumes))))
  (testing "a scenario: the actions its steps take, time passing being the clock's"
    (is (= ["action:copy/lend" "action:copy/return"]
           (clause good "scenario:a copy is lent and comes back" :exercises)))))

(deftest a-command-is-realized-by-the-method-carrying-it-out
  (testing "a method, for the command, of a multimethod dispatching on `:command`"
    (is (= ["lending.core/decide[:lend]@lending.core"] (clause good "action:copy/lend" :realized-by)))
    (is (= ["lending.core/decide[:cancel-hold]@lending.core"] (clause good "action:hold/cancel" :realized-by))))
  (testing "a dispatch on `:command` however it is written, and on nothing else"
    (is (= :command (decider/dispatch-key :command)))
    (is (= :command (decider/dispatch-key '(fn [_state command] (:command command)))))
    (is (= :command (decider/dispatch-key '(fn* [p1 p2] (:command p2)))))
    (is (nil? (decider/dispatch-key '(fn [state _] (:command state)))))
    (is (= {:command #{"lending.core/decide"} :event #{"lending.core/evolve"}}
           (decider/multimethods [good]))))
  (testing "without the code's methods, nothing is realized"
    (is (= [] (mapv :id (:targets (some #(when (= :realized-by (:rk %)) %)
                                        (:clauses (some (fn [[i iv]] (when (= "action:copy/lend" i) iv))
                                                        (:roots (domain/extract-roots [good])))))))))))

(deftest a-decider-is-read-for-what-it-emits-and-what-it-writes
  (testing "an event: the decide methods emitting it, the fold methods applying it"
    (is (= ["lending.core/decide[:lend]@lending.core"] (clause good "event::event :lent" :emitted-by)))
    (is (= ["lending.core/evolve[:lent]@lending.core"] (clause good "event::event :lent" :applied-by))))
  (testing "what a fold writes, into the function an update applies too"
    (is (= ["path:lending.core/evolve [:copies * :lent-to]" "path:lending.core/evolve [:copies * :status]"]
           (clause good "fold:lending.core/evolve[:returned]@lending.core" :fold-writes)))
    (is (= ["path:lending.core/evolve [:holds *]"]
           (clause good "fold:lending.core/evolve[:hold-cancelled]@lending.core" :fold-writes))))
  (testing "a placed attribute is held at its path, the entity's followed by its own"
    (is (= [":copy/borrower"] (clause good "path:lending.core/evolve [:copies * :lent-to]" :holds-attribute)))
    (is (= [":copy/status"] (clause good "path:lending.core/evolve [:copies * :status]" :holds-attribute)))
    (is (= ["path:lending.core/evolve [:copies *]"]
           (clause good "path:lending.core/evolve [:copies * :status]" :path-parent))))
  (testing "an entity's id is the key its path's `:*` matches, placed at that segment"
    (is (= [":copy/id"] (clause good "path:lending.core/evolve [:copies *]" :holds-attribute)))
    (is (= [":hold/id"] (clause good "path:lending.core/evolve [:holds *]" :holds-attribute)))
    (let [unit {:facts       {"unit" [{:key :unit/id :kind "stored" :props {:verdict/path [:id]}}]
                              "session" [{:key :session/id :kind "stored"} {:key :session/cwd :kind "stored"}]
                              "world" [{:key :world/id :kind "stored"}]}
                :shape-props {"unit" {:verdict/path [:units :*]} "session" {:verdict/path [:units :* :session]}
                              "world" {:verdict/path [:world]}}}]
      (is (= {:unit/id '[:units *] :session/id '[:units *] :session/cwd '[:units * :session :cwd]}
             (decider/placed unit))
          "whatever the id declares, and an id under no `:*` is not placed")))
  (testing "an attribute declaring `:verdict/path false` is derived by the adapter, not placed"
    (is (= [:patron/name] (decider/adapter-derived (lexicon-decls good))))
    (is (not (contains? (decider/placed (lexicon-decls good)) :patron/name)))
    (is (= [":patron/name"] (clause good "adapter-derived::patron/name" :derived-attribute))))
  (testing "the reading: every command realized, every event emitted and applied, and the
            attributes no fold writes"
    (with-model good
      (fn [cdb]
        (is (= {:commands   {:enacted 8 :realized 8 :unrealized []}
                :events     {:total 8 :emitted 8 :applied 8 :unapplied [] :unemitted []}
                :folds      {:total 8 :read-whole 8 :read-in-part []}
                :attributes {:placed 11 :written 10 :enclosed []
                             :unwritten [["copy/due" "[:copies * :due]"]]
                             :derived ["patron/name"]}}
               (decider/reading cdb)))))))

(deftest a-fold-body-is-read-for-the-paths-it-writes
  (let [writes (fn [body & [fns]] (#'decider/writes-of (or fns {}) 's [body]))]
    (testing "the writers, threaded, under cond->, through a let naming a part of the state"
      (is (= #{[:a] [:b :c]} (:writes (writes '(-> s (assoc :a 1) (assoc-in [:b :c] 2))))))
      (is (= #{[:a]} (:writes (writes '(cond-> s ok? (dissoc :a))))))
      (is (= #{[:a] [:b]} (:writes (writes '(let [t (assoc s :a 1)] (assoc t :b 2))))))
      (is (= '#{[:holds *]} (:writes (writes '(update s :holds dissoc h)))))
      (is (= '#{[:x * :n]} (:writes (writes '(update-in s [:x k] (fn [v] (update v :n inc)))))))
      (is (= #{[:n]} (:writes (writes '(update s :n inc))))))
    (testing "a map put at a path writes its keys"
      (is (= '#{[:a * :id] [:a * :on]} (:writes (writes '(assoc-in s [:a k] {:id k :on o}))))))
    (testing "a function of the file the state is handed to is read, any other one named"
      (is (= {:writes #{[:heard]} :unread #{}}
             (writes '(hear s e) {'hear '([st e] (update st :heard conj e))})))
      (is (= {:writes #{} :unread #{"hear-later"}} (writes '(hear-later s e))))
      (is (= {:writes #{} :unread #{}} (writes '(if (get s :a) s (count s))))))))

(deftest a-sound-domain-breaks-no-law
  (with-model good
    (fn [cdb]
      (is (= [] (law/check cdb)))
      (doseq [k domain-laws]
        (is (= #{} (law/violation-rows cdb k)) (str k))))))

(deftest every-domain-law-fires-on-its-planted-break-and-nowhere-else
  (with-model broken
    (fn [cdb]
      (is (= #{["actor ghost" "copy/lend"] ["requirement copy/missing" "copy/lend"]
               ["query copy/nowhere" "copy/report-lost"] ["attribute copy/colour" "copy/report-lost"]
               ["view desk/nothing" "librarian"]}
             (law/violation-rows cdb :domain/word-unresolved)))
      (is (= #{["copy/status :shelved → :mending"] ["copy/status :mending → :shelved"]
               ["hold/status :ready → :expired"]}
             (law/violation-rows cdb :domain/edge-unenacted)))
      (is (= #{["hold/status :expired"]} (law/violation-rows cdb :domain/state-without-exit)))
      (is (= #{["copy/damaged"]} (law/violation-rows cdb :domain/requirement-unused)))
      (is (= #{["copy/owes-collecting"]} (law/violation-rows cdb :domain/obligation-undischargeable)))
      (is (= #{["copy/due"] ["hold/copies"] ["hold/patron"]}
             (law/violation-rows cdb :domain/multiplicity-ill-formed)))
      (is (= #{["copy/renew" "renew"]} (law/violation-rows cdb :domain/command-unrealized)))
      (testing "and no other law"
        (is (= (set domain-laws) (set (map :key (law/check cdb)))))))))

(deftest an-edge-is-unenacted-only-where-a-domain-is-declared
  (testing "a vocabulary with lifecycles and no domain declares no way of moving anything"
    (let [dir (doto (io/file (System/getProperty "java.io.tmpdir") (str "fukan-lifecycle-" (System/nanoTime))) .mkdirs)
          f   (io/file dir "v.clj")]
      (spit f (str "(ns v (:require [lexicon.core :as lexicon]))\n"
                   "(def Thing [:map [:thing/id :int]\n"
                   "  [:thing/status {:lexicon/lifecycle {:initial #{:a} :edges {:a #{:b}} :terminal #{:b}}} [:enum :a :b]]])\n"
                   "(def vocabulary (lexicon/vocabulary [Thing]))\n"))
      (with-model (str dir)
        (fn [cdb] (is (= #{} (law/violation-rows cdb :domain/edge-unenacted))))))))

(deftest a-word-named-and-not-declared-is-unresolved-and-what-named-it-says-so
  (let [dir (doto (io/file (System/getProperty "java.io.tmpdir") (str "fukan-domain-" (System/nanoTime))) .mkdirs)]
    (spit (io/file dir "d.clj")
          (str "(ns d (:require [lexicon.core :as lexicon]))\n"
               "(def Thing [:map [:thing/id :int]\n"
               "  [:thing/status {:lexicon/lifecycle {:initial #{:a} :edges {:a #{:b}} :terminal #{:b}}} [:enum :a :b]]])\n"
               "(def vocabulary (lexicon/vocabulary [Thing]))\n"
               "(def behaviour '{:lexicon/behaviour :thing\n"
               "  :lexicon/actions [{:name :thing/finish :by :nobody :requires [(thing/ready ?t)]\n"
               "                     :moves {?t {:thing/status [:a :c]}} :effects [[:set ?t :thing/colour :red]]}\n"
               "                    {:name :thing/keep :by :nobody :moves {?t {:thing/status #{[:a :b] [:b :b]}}}}]})\n"
               "(def domain (lexicon/domain vocabulary {:behaviour [behaviour]}))\n"))
    (let [rs (into {} (:roots (domain/extract-roots [(str dir)])))]
      (is (= #{"unresolved:actor nobody" "unresolved:requirement thing/ready"
               "unresolved:edge thing/status :a → :c" "unresolved:attribute thing/colour"}
             (set (filter #(str/starts-with? % "unresolved:") (keys rs)))))
      (is (= ["action:thing/finish"]
             (mapv :id (:targets (first (:clauses (rs "unresolved:edge thing/status :a → :c")))))))
      (testing "a move that stays where it is takes no edge, and is no unresolved one"
        (is (= ["edge:thing/status::a->:b"] (clause* rs "action:thing/keep" :moves))))
      (testing "and no reference is left pointing at nothing"
        (is (= [] (clause* rs "action:thing/finish" :by-actor)))))))

(deftest a-domain-that-is-no-literal-is-refused
  (let [dir (doto (io/file (System/getProperty "java.io.tmpdir") (str "fukan-domain-" (System/nanoTime))) .mkdirs)]
    (spit (io/file dir "d.clj")
          (str "(ns d (:require [lexicon.core :as lexicon]))\n"
               "(def Thing [:map [:thing/id :int]])\n"
               "(def vocabulary (lexicon/vocabulary [Thing]))\n"
               "(def domain (lexicon/domain vocabulary (assemble)))\n"))
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"a domain's declarations from a literal map"
                          (domain/extract-roots [(str dir)])))))
