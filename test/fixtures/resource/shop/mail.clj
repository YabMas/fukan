(ns shop.mail
  (:require [malli.experimental :as mx]
            [shop.resources :as resources]))

(mx/defn start :- resources/Mailer [config :- resources/Config] (:mailer config))
