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
            [fukan.resource :as r]))

(def ^:private root "test/fixtures/resource")

(doseq [n ["resources" "db" "mail"]]
  (load-file (str root "/shop/" n ".clj")))

(defn- defined [resource-name] @(ns-resolve 'shop.resources resource-name))

;; ── the design, on the very vars the shop defines ────────────────────────────

(region/Region ^{:name "Db"} r-db {:prefix ["shop.db"]})
(region/Region ^{:name "Mail"} r-mail {:prefix ["shop.mail"]})
(eval '(do (require '[fukan.common.vocab.code.part])
           (fukan.common.vocab.code.part/Subdomain ^{:name "Book"} s-book
             {:depth 1 :prefix ["shop.book"] :resources [shop.resources/Database]})))

(def ^:private db
  (delay (build/model->cozo ['fukan.common.extraction.resource-test]
                            {:planes {"code" (:roots (tc/extract-roots [root]))
                                      "resources" (:roots (rx/extract-roots [root]))}})))

(defn- found [k] (set (law/violation-rows @db k)))

(deftest the-definitions-are-read-from-the-source
  (is (= #{"shop.resources/Config" "shop.resources/PrimaryPool" "shop.resources/Database" "shop.resources/Mailer"}
         (set (map first (:roots (rx/extract-roots [root]))))))
  (is (= {:roots []} (rx/extract-roots ["test/fixtures/inline"])) "none where the library is not used"))

(deftest the-mistakes-are-found-and-nothing-else
  (is (= #{["shop.book" "Mailer" "own-mailer"]} (found :resource/started-by-hand)))
  (is (= #{["shop.book" "Database" "unhanded" "view"]} (found :resource/not-handed)))
  (testing "that a connection is lent is read off `shop.db/query`"
    (is (= #{["shop.book" "Database" "stray" "row"]} (found :resource/not-lent))))
  (doseq [k [:resource/not-allowed :resource/listed-for-nothing :resource/no-such-function :resource/one-name-for-two]]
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

(defn- system [config]
  (reduce (fn [running resource]
            (let [{:keys [id needs start]} (r/component (defined resource))]
              (assoc running id (apply start (map running needs)))))
          {(r/id (defined 'Config)) config}
          '[PrimaryPool Database Mailer]))

(deftest a-resource-is-started-from-what-its-start-function-takes
  (is (= [[:primary-pool [:config]] [:database [:primary-pool]] [:mailer [:config]]]
         (map (comp (juxt :id :needs) r/component defined) '[PrimaryPool Database Mailer])))
  (let [a (system {:rows {5 "A"}}), b (system {:rows {5 "B"}})
        query (ns-resolve 'shop.db 'query)]
    (is (= ["A" "B"] (for [s [a b]] (query (r/part s (defined 'Database)) #(get (:rows %) 5)))))
    ((:stop (r/component (defined 'PrimaryPool))) (:primary-pool a))
    (is (= [false true] (map (comp deref :open? :primary-pool) [a b])))))

(deftest what-is-no-such-resource-is-refused
  (testing "a value the start function should not have made, without printing it"
    (let [e (try (system {:rows {} :mailer {:send! "secret"}}) (catch Exception e e))]
      (is (re-find #"no :mailer" (ex-message e)))
      (is (not (re-find #"secret" (pr-str (ex-data e)))))))
  (testing "one that is given, not started"
    (is (thrown-with-msg? Exception #"given to a system" (r/component (defined 'Config))))))

(deftest a-part-a-system-has-not-is-refused
  (is (nil? (r/part {:mailer nil} (defined 'Mailer))) "a system may run without a mailer, and says so")
  (is (thrown-with-msg? Exception #"no :mailer" (r/part {} (defined 'Mailer))))
  (is (thrown-with-msg? Exception #"no :database" (r/part {:database nil} (defined 'Database)))))
