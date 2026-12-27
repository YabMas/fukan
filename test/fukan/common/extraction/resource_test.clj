(ns fukan.common.extraction.resource-test
  "One small shop (`test/fixtures/resource`) that defines its resources with `fukan.resource`: what fukan
   reads of it, and what runs of it, from the same definitions."
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [fukan.common.extraction.core :as tc]
            [fukan.common.extraction.resource :as rx]
            [fukan.common.vocab.code.part]
            [fukan.common.vocab.code.region :as region]
            [fukan.cozo.build :as build]
            [fukan.cozo.law :as law]
            [fukan.infra.model]
            [fukan.resource :as r]
            [fukan.system :as system]))

(def ^:private root "test/fixtures/resource")

(doseq [n ["db/resource" "mail/resource" "system" "db" "mail"]]
  (load-file (str root "/shop/" n ".clj")))

(def ^:private home '{PrimaryPool shop.db.resource, Database shop.db.resource, Mailer shop.mail.resource})
(defn- defined "Where its area defines it." [n] @(ns-resolve (home n) n))
(defn- offered "Where the system hands it out." [n] @(ns-resolve 'shop.system n))

;; ── the design, on the very vars the shop defines ────────────────────────────

(region/Region ^{:name "Db"} r-db {:prefix ["shop.db"]})
(region/Region ^{:name "Mail"} r-mail {:prefix ["shop.mail"]})
(region/Region ^{:name "Web"} r-web {:prefix ["shop.web"] :injects true})
(eval '(do (require '[fukan.common.vocab.code.part])
           (fukan.common.vocab.code.part/Subdomain ^{:name "Book"} s-book
             {:depth 1 :prefix ["shop.book"] :resources [shop.db.resource/Database]})))

(def ^:private db
  (delay (build/model->cozo ['fukan.common.extraction.resource-test]
                            {:planes {"code" (:roots (tc/extract-roots [root]))
                                      "resources" (:roots (rx/extract-roots [root]))}})))

(defn- found [k] (set (law/violation-rows @db k)))

(deftest the-definitions-are-read-from-the-source
  (is (= #{"shop.db.resource/PrimaryPool" "shop.db.resource/Database" "shop.mail.resource/Mailer"
           "registry shop.system" "unpacking shop.web" "unpacking shop.book"}
         (set (map first (:roots (rx/extract-roots [root]))))))
  (is (= {:roots []} (rx/extract-roots ["test/fixtures/inline"])) "none where the library is not used"))

(deftest the-mistakes-are-found-and-nothing-else
  (is (= #{["shop.book" "Mailer" "own-mailer"]} (found :resource/started-by-hand)))
  (is (= #{["shop.book" "Database" "unhanded" "view"]} (found :resource/not-handed)))
  (testing "that a connection is lent is read off `shop.db/query`"
    (is (= #{["shop.book" "Database" "stray" "row"]} (found :resource/not-lent))))
  (testing "that a system is taken apart in an area that injects nothing"
    (is (= #{["shop.book"]} (found :system/unpacked-elsewhere))))
  (doseq [k [:resource/not-registered :system/holds-more :resource/not-allowed :resource/no-such-function :resource/one-name-for-two]]
    (is (= #{} (found k)) (str k))))

(deftest a-definition-that-cannot-be-read-throws
  (let [f (java.io.File/createTempFile "resource" ".clj")
        read-of (fn [form] (spit f (str "(ns x (:require [fukan.resource :refer [Resource]]))\n" form))
                  (rx/extract-roots [(str f)]))]
    (try
      (is (thrown-with-msg? Exception #"quoted, qualified symbol" (read-of "(Resource A \"a\" {:schema :any :start start-a})")))
      (is (thrown-with-msg? Exception #"a name, a docstring and a map" (read-of "(Resource A {:schema :any})")))
      (finally (io/delete-file f)))))

;; ── the same definitions, running ────────────────────────────────────────────

(defn- component [n]
  (case n
    PrimaryPool (system/component (defined n) :config :db)
    Mailer      (system/component (offered n) :config :mailer)
    Database    (system/component (offered n))))

(defn- run [config]
  (reduce (fn [running n]
            (let [{:keys [id needs start]} (component n)]
              (assoc running id (apply start (map running needs)))))
          {:config config}
          '[PrimaryPool Database Mailer]))

(deftest a-resource-is-started-from-what-its-start-function-takes
  (is (= [[:primary-pool [:config]] [:database [:primary-pool]] [:mailer [:config]]]
         (map (comp (juxt :id :needs) component) '[PrimaryPool Database Mailer])))
  (let [a (run {:db {:rows {5 "A"}}}), b (run {:db {:rows {5 "B"}}})
        query (ns-resolve 'shop.db 'query)]
    (is (= ["A" "B"] (for [s [a b]] (query (system/part s (offered 'Database)) #(get (:rows %) 5)))))
    ((:stop (component 'PrimaryPool)) (:primary-pool a))
    (is (= [false true] (map (comp deref :open? :primary-pool) [a b])))))

(deftest what-is-no-such-resource-is-refused
  (testing "a value the start function should not have made, and settings it does not take, unprinted"
    (doseq [[config said] [[{:db {:rows {}} :mailer {:send! "secret"}} #"no :mailer"]
                           [{:db {:rows "secret"}} #"settings of :primary-pool"]]]
      (let [e (try (run config) (catch Exception e e))]
        (is (re-find said (ex-message e)))
        (is (not (re-find #"secret" (pr-str (ex-data e))))))))
  (testing "settings nobody gives, or nobody takes"
    (is (thrown-with-msg? Exception #"nothing says where" (system/component (defined 'PrimaryPool))))
    (is (thrown-with-msg? Exception #"takes no settings" (system/component (defined 'Database) :config :db)))))

(deftest a-registered-resource-is-the-same-one
  (is (= (r/id (defined 'Database)) (r/id (offered 'Database))))
  (is (thrown-with-msg? Exception #"Not a Resource" (system/registered [:map]))))

(deftest a-part-a-system-has-not-is-refused
  (is (nil? (system/part {:mailer nil} (offered 'Mailer))) "a system may run without a mailer, and says so")
  (is (thrown-with-msg? Exception #"no :mailer" (system/part {} (offered 'Mailer))))
  (is (thrown-with-msg? Exception #"no :database" (system/part {:database nil} (offered 'Database))))
  (is (thrown-with-msg? Exception #"not registered" (system/part {:primary-pool {:rows {}}} (defined 'PrimaryPool)))
      "what nobody registers is not handed out, even where the system has it"))
