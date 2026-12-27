(ns fukan.system
  "A running system: what it is made of, and how a resource gets out of it.

     (ns shop.system
       (:require [fukan.system :as system] [shop.db.resource :as db] [shop.mail.resource :as mail]))

     (system/register db/Database)
     (system/register mail/Mailer)

   Such a namespace is the list of what the system hands out, and holds nothing else. Who starts a piece of
   work names a resource there, `(system/part running shop.system/Database)`, and so needs no way to the area
   that defines it. A running system is a map, `{id handle}`; this library keeps none."
  (:require [fukan.resource :as resource]
            [malli.core :as m]))

(defn registered
  "`resource`, as one a system hands out."
  [resource]
  (resource/id resource)                ; throws for what is no resource
  (m/schema (into [:schema (assoc (m/properties resource) ::registered true)] (m/children resource))))

(defmacro register
  "Says that the system hands out `resource`, and defines it here under its own name: `db/Database` as
   `Database`. It is the same resource, so a signature may name either."
  [resource]
  (when-not (qualified-symbol? resource)
    (throw (ex-info "register takes the name of a resource another namespace defines" {:given resource})))
  `(def ~(symbol (name resource)) (registered ~resource)))

(defn- signature
  "What the function named `start` takes and answers, `[[schema …] schema]`, as its `mx/defn` says."
  [start]
  (let [{fn-ns :ns fn-name :name} (meta (requiring-resolve start))
        form (some-> (get-in (m/function-schemas) [(ns-name fn-ns) fn-name :schema]) m/schema)]
    (when-not (= :=> (some-> form m/type))
      (throw (ex-info (str start " starts a resource, so its signature is written with mx/defn, in one arity") {:start start})))
    (let [[in out] (m/children form)]
      [(m/children in) out])))

(defn- checked
  "`value`, when it is a `schema`. It may hold a secret, so only where it is wrong is told."
  [schema value message data]
  (when-not (m/validate schema value)
    (throw (ex-info message (assoc data :wrong-at (mapv :in (:errors (m/explain schema value)))))))
  value)

(defn component
  "How `resource` is started and stopped, as a map a runner takes: `:id`, `:needs`, the ids of what its
   start function takes, in order, `:start`, called with those, and `:stop` when there is one.

   Where the start function takes settings, which are no resource, the caller says where they come from:
   the id `from` of what the system has them in, and `read`, a function of that.

     (component PrimaryPool :config :postgres/config)

   Throws when the start function does not say it answers `resource`, or takes settings nobody gives.
   `:start` throws when the settings are not what the function takes, or what it made is no `resource`."
  ([resource] (component resource nil nil))
  ([resource from read]
   (let [{::resource/keys [start stop]} (m/properties resource)
         own-id (resource/id resource)]
     (when-not start
       (throw (ex-info (str own-id " is given to a system and not started by one") {:resource own-id})))
     (let [[takes made] (signature start)
           resource-id  #(::resource/id (m/properties %))]
       (when-not (= own-id (resource-id made))
         (throw (ex-info (str start " does not say it answers " own-id) {:resource own-id :start start})))
       (when-not (= (count (remove resource-id takes)) (if from 1 0))
         (throw (ex-info (str start (if from " takes no settings, or more than one thing that is no resource"
                                        " takes something that is no resource, and nothing says where it comes from"))
                         {:resource own-id :start start})))
       (cond-> {:id own-id
                :needs (mapv #(or (resource-id %) from) takes)
                :start (fn [& handed]
                         (->> (map (fn [schema handle]
                                     (if (resource-id schema)
                                       handle
                                       (checked schema (read handle) (str "The settings of " own-id " are not what " start " takes")
                                                {:resource own-id})))
                                   takes handed)
                              (apply (requiring-resolve start))
                              (#(checked resource % (str start " made something that is no " own-id) {:resource own-id}))))}
         stop (assoc :stop (fn [handle] ((requiring-resolve stop) handle))))))))

(defn part
  "`resource`, out of the running `system`, `{id handle}`. Throws, naming it, when nobody registered it, and
   when the system has none, or has nil for one it may not run without."
  [system resource]
  (let [own-id (resource/id resource)
        handle (get system own-id ::absent)]
    (when-not (::registered (m/properties resource))
      (throw (ex-info (str own-id " is not registered, so no system hands it out") {:error-condition ::unregistered :resource own-id})))
    (when (or (= ::absent handle)
              (and (nil? handle) (not (m/validate resource nil))))
      (throw (ex-info (str "This system has no " own-id) {:error-condition ::absent :resource own-id})))
    handle))
