(ns fukan.common.vocab.code.resource-test
  "`Resource`: what an area requires is what its code may have, and a function has a resource by its
   signature. What has to hold: each law finds the function and not its neighbours, a loan is told from
   the resource that lends it, and a design that declares no resource asserts nothing."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.canvas.core.structure :refer [defrelation defstructure]]
            [fukan.common.extraction.clojure.method :as clj-method]
            [fukan.common.extraction.clojure.module :as clj-module]
            [fukan.common.extraction.clojure.operation :as clj-op]
            [fukan.common.typing.malli]
            [fukan.common.vocab.code.part :as part]
            [fukan.common.vocab.code.region :as region]
            [fukan.common.vocab.code.resource :as resource]
            [fukan.cozo.build :as build]
            [fukan.cozo.law :as law]
            ;; the composition root: registers the Clojure FACT extractor and the Cozo check engine
            [fukan.infra.model]))

(defn- found [db k] (set (law/violation-rows db k)))

;; ── the code: a pool that lends a connection, and a mailer that lends nothing ─

(declare open! licence-view licence-row rename! handler price greet send! digest)

;; Provides the pool: hands `f` a connection of it.
(clj-op/Fn ^{:name "open!"} open! {:signature [:=> [:cat Pool [:=> [:cat Conn] :any]] :any]})
;; The operation, the step it runs, and a function of values between them.
(clj-op/Fn ^{:name "licence-view"} licence-view
  {:signature [:=> [:cat Pool :int] :any] :calls [open! licence-row price]})
(clj-op/Fn ^{:name "licence-row"} licence-row {:signature [:=> [:cat Conn :int] :any]})
(clj-op/Fn ^{:name "price"} price {:signature [:=> [:cat :int] :int]})
;; Where the resource is taken out of the running system.
(clj-op/Fn ^{:name "handler"} handler {:signature [:=> [:cat :map] :any] :calls [licence-view]})
;; What the runner calls, and nobody else.
(clj-op/Fn ^{:name "start-pool"} start-pool {:signature [:=> [:cat Config] Pool]})
(clj-op/Fn ^{:name "start-mail"} start-mail {:signature [:=> [:cat Config] Mail]})
;; Mail lends nothing: what it takes a function for is none of its own.
(clj-op/Fn ^{:name "send!"} send! {:signature [:=> [:cat Mail :string] :any]})
(clj-op/Fn ^{:name "digest"} digest {})
(clj-op/Fn ^{:name "greet"} greet {:signature [:=> [:cat Mail] :any] :calls [send!]})

(clj-module/Ns ^{:name "app.db.open"}     ns-open     {:child [start-pool open!]})
(clj-module/Ns ^{:name "app.mail.out"}    ns-mail     {:child [start-mail send! digest]})
(clj-module/Ns ^{:name "app.domain.book"} ns-book     {:child [licence-view licence-row price]})
(clj-module/Ns ^{:name "app.domain.hello"} ns-hello   {:child [greet]})
(clj-module/Ns ^{:name "app.web.page"}    ns-page     {:child [handler]})

(def ^:private code
  [#'open! #'licence-view #'licence-row #'price #'handler #'send! #'digest #'greet #'start-pool #'start-mail
   #'ns-open #'ns-mail #'ns-book #'ns-hello #'ns-page])

;; ── the design ───────────────────────────────────────────────────────────────

(resource/Resource ^{:name "Pool"} pool {:start "app.db.open/start-pool"})
(resource/Resource ^{:name "Mail"} mail {:start "app.mail.out/start-mail"})
(resource/Resource ^{:name "Config"} config {})
(resource/Registry ^{:name "app.system"} app-system {:registers [pool mail]})

(region/Region ^{:name "Db"}     r-db     {:prefix ["app.db"]})
(region/Region ^{:name "Post"}   r-post   {:prefix ["app.mail"]})
(region/Region ^{:name "Domain"} r-domain {:prefix ["app.domain"]})
(region/Region ^{:name "Web"}    r-web    {:prefix ["app.web"] :injects true})
(part/Subdomain ^{:name "Book"}  s-book   {:sits-in r-domain :depth 1 :prefix ["app.domain.book"] :resources [pool]})
(part/Subdomain ^{:name "Hello"} s-hello  {:sits-in r-domain :depth 1 :prefix ["app.domain.hello"] :resources [mail]})

(def ^:private design [#'pool #'mail #'config #'app-system #'r-db #'r-post #'r-domain #'r-web #'s-book #'s-hello])

(def ^:private laws
  [:resource/not-allowed :resource/not-handed :resource/not-lent
   :resource/no-such-function :resource/started-by-hand :resource/one-name-for-two
   :resource/not-registered :system/holds-more :system/unpacked-elsewhere])

(defn- built
  "The model of the code and the design, less the vars `without`, and with those of `more`."
  [without & more]
  (build/vars->cozo (into (vec (remove (set without) (into code design))) more)))

(deftest code-that-has-what-its-area-requires-breaks-nothing
  (let [db (built [])]
    (doseq [k laws]
      (is (= #{} (found db k)) (str k)))))

(deftest a-design-without-resources-asserts-nothing
  (let [db (build/vars->cozo code)]
    (doseq [k laws]
      (is (= #{} (found db k)) (str k)))))

;; ── code that breaks one ─────────────────────────────────────────────────────

(clj-op/Fn ^{:name "peek"} peek-fn {:signature [:=> [:cat Pool] :any] :calls [open!]})
(clj-op/Fn ^{:name "label"} label {:calls [digest]})
(clj-module/Ns ^{:name "app.domain.hello.peek"} ns-peek {:child [peek-fn label]})

(deftest code-has-a-resource-its-area-does-not-list
  (testing "it is had by who takes or opens it, not by who calls a helper beside the code that makes it"
    (is (= #{["app.domain.hello.peek" "Pool" "peek"]}
           (found (built [] #'peek-fn #'label #'ns-peek) :resource/not-allowed)))))

(part/Mechanism ^{:name "Openers"} m-openers {:sits-in r-db :prefix ["app.db.open"]})
(clj-op/Fn ^{:name "tables"} tables {:signature [:=> [:cat Pool] :any]})
(clj-module/Ns ^{:name "app.db.tables"} ns-tables {:child [tables]})

(deftest the-innermost-area-owns-what-its-code-starts
  (is (= #{} (found (built [] #'tables #'ns-tables) :resource/not-allowed)) "the region, where no part holds the start")
  (is (= #{["app.db.tables" "Pool" "tables"]}
         (found (built [] #'m-openers #'tables #'ns-tables) :resource/not-allowed))
      "its part, and the rest of the region lists it like anybody"))

(clj-op/Fn ^{:name "nightly"} nightly {:calls [licence-view]})
(clj-op/Fn ^{:name "patch"} patch {:calls [licence-row]})
(clj-op/Fn ^{:name "restep"} restep {:signature [:=> [:cat Conn] :any] :calls [licence-view licence-row]})
(clj-module/Ns ^{:name "app.domain.book.odd"} ns-odd {:child [nightly patch restep]})

(deftest a-caller-holds-what-the-callee-takes
  (let [db (built [] #'nightly #'patch #'restep #'ns-odd)]
    (testing "an operation is called by who takes the resource, or where resources are taken out of the
              system. A step that calls one would open a second unit of work, so the loan is not enough"
      (is (= #{["app.domain.book.odd" "Pool" "nightly" "licence-view"]
               ["app.domain.book.odd" "Pool" "restep" "licence-view"]}
             (found db :resource/not-handed))))
    (testing "a step is called by who holds the loan or the resource that lends it"
      (is (= #{["app.domain.book.odd" "Pool" "patch" "licence-row"]}
             (found db :resource/not-lent))))))

(clj-op/Fn ^{:name "page-step"} page-step {:calls [licence-row]})
(clj-module/Ns ^{:name "app.web.step"} ns-page-step {:child [page-step]})

;; A multimethod says what its methods are handed; a method has no signature of its own.
(clj-op/Fn ^{:name "panel"} panel {:signature [:=> [:cat Pool :map] :any]})
(clj-method/Method ^{:name "panel/cards"} panel-cards {:fulfils panel :calls [licence-view]})
(clj-op/Fn ^{:name "row-part"} row-part {:signature [:=> [:cat Conn] :any]})
(clj-method/Method ^{:name "row-part/licence"} row-part-licence {:fulfils row-part :calls [licence-row]})
(clj-op/Fn ^{:name "plain"} plain {})
(clj-method/Method ^{:name "plain/cards"} plain-cards {:fulfils plain :calls [licence-view licence-row]})
(clj-module/Ns ^{:name "app.domain.book.panel"} ns-panel
  {:child [panel panel-cards row-part row-part-licence plain plain-cards]})
(clj-module/Ns ^{:name "app.domain.hello.panel"} ns-elsewhere {:child [panel-cards]})

(deftest a-method-takes-what-its-multimethod-declares
  (let [db (built [] #'panel #'panel-cards #'row-part #'row-part-licence #'plain #'plain-cards #'ns-panel)]
    (testing "the resource, and a method of a multimethod that declares nothing takes nothing"
      (is (= #{["app.domain.book.panel" "Pool" "plain/cards" "licence-view"]}
             (found db :resource/not-handed))))
    (testing "the loan"
      (is (= #{["app.domain.book.panel" "Pool" "plain/cards" "licence-row"]}
             (found db :resource/not-lent)))))
  (testing "so it is held to what its own area may have, wherever the multimethod is"
    (is (= #{["app.domain.hello.panel" "Pool" "panel/cards"]}
           (found (built [] #'panel #'panel-cards #'ns-elsewhere) :resource/not-allowed)))))

(deftest where-resources-are-injected-no-loan-is
  (is (= #{["app.web.step" "Pool" "page-step" "licence-row"]}
         (found (built [] #'page-step #'ns-page-step) :resource/not-lent))))

(resource/Resource ^{:name "Lost"} lost {:start "app.db.open/strat"})
(resource/Resource ^{:name "Mail"} other-mail {})

(deftest a-resource-is-named-once-and-by-functions-the-code-has
  (is (= #{["Lost" "app.db.open" "strat"]} (found (built [] #'lost) :resource/no-such-function)))
  (is (= #{["Mail" "Mail" "Mail"]} (found (built [] #'other-mail) :resource/one-name-for-two))))

(clj-op/Fn ^{:name "own"} own {:calls [start-mail]})
(clj-module/Ns ^{:name "app.mail.own"} ns-own {:child [own]})

(deftest nobody-starts-a-resource-but-the-runner
  (is (= #{["app.mail.own" "Mail" "own"]} (found (built [] #'own #'ns-own) :resource/started-by-hand))
      "the area that owns it included"))

;; ── the system that hands them out ───────────────────────────────────────────

(resource/Registry ^{:name "app.system"} mail-only {:registers [mail] :also "defn helper"})
(clj-op/Fn ^{:name "pooled"} pooled {:signature [:=> [:cat Pool] :any]})
(clj-module/Ns ^{:name "app.web.pooled"} ns-pooled {:child [pooled]})

(deftest only-what-a-system-registers-is-handed-out
  (let [db (built [#'app-system] #'mail-only #'pooled #'ns-pooled)]
    (is (= #{["Book" "Pool"]} (found db :resource/not-registered)) "an area waits for what never comes")
    (is (= #{["app.web.pooled" "Pool" "pooled"]} (found db :resource/not-allowed)) "nor may the injecting area have it")
    (is (= #{["app.system" "defn helper"]} (found db :system/holds-more))))
  (is (= #{} (found (built [] #'pooled #'ns-pooled) :resource/not-allowed)) "registered, it may"))

(resource/Unpacking ^{:name "u1"} at-the-edge {:in "app.web.page"})
(resource/Unpacking ^{:name "u2"} inside {:in "app.domain.book"})

(deftest a-system-is-taken-apart-at-the-edge
  (is (= #{["app.domain.book"]} (found (built [] #'at-the-edge #'inside) :system/unpacked-elsewhere))))

;; ── what a project adds of its own ───────────────────────────────────────────
;; Code on its way there still reads a resource from a variable. fukan has no word for that and leaves the
;; two heads open.

(clj-op/Fn ^{:name "complete"} complete {:reads-variable ["app.ai.router/router"]})
(clj-module/Ns ^{:name "app.domain.hello.ai"} ns-ai {:child [complete]})
(resource/Resource ^{:name "Models"} models {})
(defrelation :reads-models "for this test" (:sub :uses-resource) [?f ?r]
  [(reads-variable ?f ?v) (is ?v :fukan.common.vocab.code.variable/Variable) [?v :val/value "app.ai.router/router"] (is ?r ::resource/Resource) [?r :entity/name "Models"]])

(deftest a-project-says-who-else-has-a-resource
  (is (= #{["app.domain.hello.ai" "Models" "complete"]}
         (found (built [] #'complete #'ns-ai #'models) :resource/not-allowed))))

;; ── a kind of area a project declares, which fukan names nowhere ─────────────

(defstructure Office
  "A project's own kind of area."
  {}
  (sub region/Area))

(Office ^{:name "Desk"}      desk      {:prefix ["app.domain.hello"]})
(Office ^{:name "Mail desk"} mail-desk {:prefix ["app.domain.hello"] :resources [mail]})

(deftest a-projects-own-kind-of-area-is-held-to-the-laws
  (is (= #{["app.domain.hello" "Mail" "greet"]} (found (built [#'s-hello] #'desk) :resource/not-allowed)))
  (is (empty? (found (built [#'s-hello] #'mail-desk) :resource/not-allowed)) "listing it is enough"))
