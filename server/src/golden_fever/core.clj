(ns golden-fever.core
  (:require [golden-fever.net :as net]))

(defn -main [& _args]
  (let [{:keys [ws-port tcp-port stop!]} (net/start!)]
    (println "Golden Fever server started:")
    (println (str "  WebSocket (client): ws://localhost:" ws-port))
    (println (str "  TCP (Prolog bot):   localhost:" tcp-port))
    (println "Press Ctrl+C to stop.")
    (.addShutdownHook (Runtime/getRuntime)
                      (Thread. ^Runnable stop!))
    @(promise)))