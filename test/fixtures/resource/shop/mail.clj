(ns shop.mail
  (:require [malli.experimental :as mx]
            [shop.mail.resource :as resource]))

(mx/defn start :- resource/Mailer [settings :- :any] settings)
