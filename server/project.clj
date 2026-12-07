(defproject golden-fever "0.1.0-SNAPSHOT"
  :description "Golden Fever multiplayer STM server"
  :dependencies [[org.clojure/clojure "1.11.1"]
                 [http-kit "2.8.0"]]
  :main ^:skip-aot golden-fever.core
  :target-path "target/%s"
  :profiles {:uberjar {:aot :all}})