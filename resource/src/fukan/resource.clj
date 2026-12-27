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

   It is defined in the area that starts it, in a namespace of its own that loads nothing of the code
   behind it, since the design loads it too. `fukan.system` makes a running system of resources.

   The two are all of it that runs in production, and need nothing of fukan but Malli."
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
     takes the resources this one needs, in order, and answers this one. It may
     also take one thing that is no resource, its settings (`fukan.system/component`). Left out for what
     a system is given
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
