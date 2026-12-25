(ns fukan.resource
  "`Resource`: what a running system makes once and hands to the code that needs it, defined once for
   the design, the signatures and the code that starts it.

     (Resource Database
       \"The way to the shop's data.\"
       {:schema [:map [:primary :any]]
        :start  'shop.db/database
        :stop   'shop.db/close})

   The var is a Malli schema, so a signature names it as it names any other: `[database :- Database]`.
   A design written in fukan names the same var on the areas whose code may have it, and fukan reads
   this form from the source.

   This library is all of it that runs in production, and needs nothing of fukan but Malli."
  (:require [clojure.string :as str]
            [malli.core :as m]))

(defn- kebab
  "`CrmClient` as `:crm-client`."
  [resource-name]
  (keyword (str/lower-case (str/replace (str resource-name) #"(?<=[a-z0-9])(?=[A-Z])" "-"))))

(defmacro Resource
  "Defines `resource-name` as a resource.

   - `:schema` what it is, in Malli. `[:maybe …]` for one a system may run without
   - `:start` the quoted name of the function that makes it. Its signature is written with `mx/defn`: it
     takes the resources this one needs, in order, and answers this one. Left out for what a system is
     given, such as its configuration
   - `:stop` the quoted name of the function that ends it, called with it. Left out when there is nothing to
     end

   Both are names, so that defining a resource loads nothing of the code behind it."
  [resource-name doc {:keys [schema start stop] :as definition}]
  (when-let [unknown (seq (remove #{:schema :start :stop} (keys definition)))]
    (throw (ex-info (str "A Resource says :schema, :start and :stop, and nothing else: " resource-name) {:unknown (vec unknown)})))
  (when-not (contains? definition :schema)
    (throw (ex-info (str "A Resource says what it is, under :schema: " resource-name) {:resource resource-name})))
  `(def ~resource-name ~doc
     (m/schema [:schema {::id ~(kebab resource-name) ::start ~start ::stop ~stop} ~schema])))

(defn id
  "The key a running system keeps `resource` under: its name, `CrmClient` as `:crm-client`. A signature
   says no more than the name either, so two resources have two names."
  [resource]
  (or (::id (m/properties resource))
      (throw (ex-info "Not a Resource" {:given resource}))))

(defn- signature
  "What the function named `start` takes and answers, `[[schema …] schema]`, as its `mx/defn` says."
  [start]
  (let [{fn-ns :ns fn-name :name} (meta (requiring-resolve start))
        form (some-> (get-in (m/function-schemas) [(ns-name fn-ns) fn-name :schema]) m/schema)]
    (when-not (= :=> (some-> form m/type))
      (throw (ex-info (str start " starts a resource, so its signature is written with mx/defn, in one arity") {:start start})))
    (let [[in out] (m/children form)]
      [(m/children in) out])))

(defn component
  "How `resource` is started and stopped, as a map a runner takes: `:id`, `:needs`, the ids of what its
   start function takes, in order, `:start`, called with those, and `:stop` when there is one. Throws when
   the start function does not say it answers `resource`. `:start` throws when what it made is not one."
  [resource]
  (let [{::keys [start stop]} (m/properties resource)
        own-id (id resource)]
    (when-not start
      (throw (ex-info (str own-id " is given to a system and not started by one") {:resource own-id})))
    (let [[needs made] (signature start)]
      (when-not (= own-id (::id (m/properties made)))
        (throw (ex-info (str start " does not say it answers " own-id) {:resource own-id :start start})))
      (cond-> {:id own-id
               :needs (mapv id needs)
               :start (fn [& handed]
                        (let [handle (apply (requiring-resolve start) handed)]
                          (when-not (m/validate resource handle)
                            ;; What it made may hold a secret, so only where it is wrong is told.
                            (throw (ex-info (str start " made something that is no " own-id)
                                            {:resource own-id
                                             :wrong-at (mapv :in (:errors (m/explain resource handle)))})))
                          handle))}
        stop (assoc :stop (fn [handle] ((requiring-resolve stop) handle)))))))

(defn part
  "`resource`, out of the running `system`, `{id handle}`. Throws, naming it, when the system has none, or
   has nil for one it may not run without."
  [system resource]
  (let [own-id (id resource)
        handle (get system own-id ::absent)]
    (when (or (= ::absent handle)
              (and (nil? handle) (not (m/validate resource nil))))
      (throw (ex-info (str "This system has no " own-id) {:error-condition ::absent :resource own-id})))
    handle))
