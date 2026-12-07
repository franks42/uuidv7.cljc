(ns uuidv7.cli-test
  "Integration tests for bin/uuidv7 (the UUIDv7 CLI).

  Each test shells out to the script and asserts on stdout, stderr,
  and exit code. The script must be executable and present at
  bin/uuidv7 relative to the working directory (the repo root when
  invoked via `bb test:cli`)."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.java.shell :as shell]
            [clojure.string :as str]
            [clojure.edn :as edn]
            [com.github.franks42.uuidv7.core :as uuidv7]))

(def cli-bin "bin/uuidv7")

(defn run
  "Invoke the CLI with the given args and optional stdin. Returns
  {:exit, :out, :err}."
  ([args]            (run args nil))
  ([args stdin]
   (apply shell/sh
          (concat [cli-bin] args
                  (when stdin [:in stdin])))))

;; ----- top-level surface -----

(deftest version-flag
  (let [{:keys [exit out]} (run ["--version"])]
    (is (= 0 exit))
    (is (str/starts-with? out "uuidv7 "))))

(deftest help-flag
  (let [{:keys [exit out]} (run ["--help"])]
    (is (= 0 exit))
    (is (str/includes? out "USAGE"))
    (is (str/includes? out "gen"))
    (is (str/includes? out "parse"))
    (is (str/includes? out "valid"))))

(deftest no-args-prints-help
  (let [{:keys [exit out]} (run [])]
    (is (= 0 exit))
    (is (str/includes? out "uuidv7"))))

(deftest unknown-subcommand-exits-2
  (let [{:keys [exit err]} (run ["frobnicate"])]
    (is (= 2 exit))
    (is (str/includes? err "unknown subcommand"))))

;; ----- gen -----

(deftest gen-default-format
  (let [{:keys [exit out]} (run ["gen"])
        line (str/trim out)]
    (is (= 0 exit))
    (is (re-matches #"[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}" line)
        "matches UUIDv7 hex shape with version 7 and variant 10xx")))

(deftest gen-format-urn
  (let [{:keys [exit out]} (run ["gen" "--format" "urn"])
        line (str/trim out)]
    (is (= 0 exit))
    (is (str/starts-with? line "urn:uuid:"))
    (is (re-matches #"urn:uuid:[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}" line))))

(deftest gen-format-edn
  (let [{:keys [exit out]} (run ["gen" "--format" "edn"])
        line (str/trim out)
        record (edn/read-string line)]
    (is (= 0 exit))
    (is (uuid? (:uuid record)))
    (is (str/starts-with? (:uri record) "urn:uuid:"))
    (is (instance? java.util.Date (:datetime record)))
    (is (vector? (:counter record)))
    (is (= 3 (count (:counter record))))))

(deftest gen-output-file
  (let [out-path (str (System/getProperty "java.io.tmpdir") "/uuidv7-cli-test.txt")]
    (try
      (let [{:keys [exit]} (run ["gen" "--output" out-path])]
        (is (= 0 exit))
        (let [line (str/trim (slurp out-path))]
          (is (re-matches #"[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}" line))))
      (finally
        (.delete (java.io.File. out-path))))))

(deftest gen-uuids-are-uuidv7s
  (testing "successive gen calls produce different UUIDs"
    (let [u1 (str/trim (:out (run ["gen"])))
          u2 (str/trim (:out (run ["gen"])))]
      (is (not= u1 u2)))))

;; ----- parse -----

(deftest parse-positional-default-edn
  (let [u (str/trim (:out (run ["gen"])))
        {:keys [exit out]} (run ["parse" u])
        record (edn/read-string (str/trim out))]
    (is (= 0 exit))
    (is (= (java.util.UUID/fromString u) (:uuid record)))
    (is (= (str "urn:uuid:" u) (:uri record)))))

(deftest parse-positional-format-uuid
  (testing "parse --format uuid is essentially identity for valid v7 input"
    (let [u (str/trim (:out (run ["gen"])))
          {:keys [exit out]} (run ["parse" u "--format" "uuid"])]
      (is (= 0 exit))
      (is (= u (str/trim out))))))

(deftest parse-positional-format-urn
  (let [u (str/trim (:out (run ["gen"])))
        {:keys [exit out]} (run ["parse" u "--format" "urn"])]
    (is (= 0 exit))
    (is (= (str "urn:uuid:" u) (str/trim out)))))

(deftest parse-positional-after-flags
  (testing "positional UUID can appear after flags"
    (let [u (str/trim (:out (run ["gen"])))
          {:keys [exit out]} (run ["parse" "--format" "urn" u])]
      (is (= 0 exit))
      (is (= (str "urn:uuid:" u) (str/trim out))))))

(deftest parse-stdin
  (let [u (str/trim (:out (run ["gen"])))
        {:keys [exit out]} (run ["parse" "--format" "uuid"] (str u "\n"))]
    (is (= 0 exit))
    (is (= u (str/trim out)))))

(deftest parse-stdin-multiple
  (let [u1 (str/trim (:out (run ["gen"])))
        u2 (str/trim (:out (run ["gen"])))
        u3 (str/trim (:out (run ["gen"])))
        {:keys [exit out]} (run ["parse" "--format" "uuid"]
                                (str u1 "\n" u2 "\n" u3 "\n"))]
    (is (= 0 exit))
    (is (= [u1 u2 u3] (str/split-lines (str/trim out))))))

(deftest parse-non-v7-uuid-exits-1
  (testing "v4 UUID is rejected"
    (let [{:keys [exit err]} (run ["parse" "550e8400-e29b-41d4-a716-446655440000"])]
      (is (= 1 exit))
      (is (str/includes? err "not a UUIDv7")))))

(deftest parse-malformed-uuid-exits-1
  (let [{:keys [exit err]} (run ["parse" "not-a-uuid"])]
    (is (= 1 exit))
    (is (str/includes? err "malformed UUID"))))

(deftest parse-positional-and-input-exits-2
  (let [{:keys [exit err]} (run ["parse" "0195-fake" "--input" "/tmp/whatever"])]
    (is (= 2 exit))
    (is (str/includes? err "mutually exclusive"))))

;; ----- valid -----

(deftest valid-positive
  (let [u (str/trim (:out (run ["gen"])))
        {:keys [exit out]} (run ["valid" u])]
    (is (= 0 exit))
    (is (str/blank? out)
        "valid emits no stdout — it's pure exit-code predicate")))

(deftest valid-rejects-v4
  (let [{:keys [exit err]} (run ["valid" "550e8400-e29b-41d4-a716-446655440000"])]
    (is (= 1 exit))
    (is (str/includes? err "not a UUIDv7"))))

(deftest valid-rejects-malformed
  (let [{:keys [exit err]} (run ["valid" "not-a-uuid"])]
    (is (= 1 exit))
    (is (str/includes? err "malformed UUID"))))

(deftest valid-stdin-multiple-all-pass
  (let [u1 (str/trim (:out (run ["gen"])))
        u2 (str/trim (:out (run ["gen"])))
        u3 (str/trim (:out (run ["gen"])))
        {:keys [exit]} (run ["valid"] (str u1 "\n" u2 "\n" u3 "\n"))]
    (is (= 0 exit))))

(deftest valid-fail-fast-on-first-bad
  (let [u-good (str/trim (:out (run ["gen"])))
        u-bad  "550e8400-e29b-41d4-a716-446655440000"
        {:keys [exit err]} (run ["valid"] (str u-good "\n" u-bad "\n"))]
    (is (= 1 exit))
    (is (str/includes? err "not a UUIDv7"))))

;; ----- canonical form only -----
;; java.util.UUID/fromString accepts short groups ("1-1-7000-8000-1" reads
;; as 00000001-0001-7000-8000-000000000001), so the CLI must check the
;; 8-4-4-4-12 shape itself.

(def non-canonical-v7
  ["1-1-7000-8000-1"
   "0195a4c8-1234-7abc-8bcd-0123456789ab0"
   "{0195a4c8-1234-7abc-8bcd-0123456789ab}"])

(deftest valid-rejects-non-canonical-form
  (doseq [s non-canonical-v7]
    (let [{:keys [exit err]} (run ["valid" s])]
      (is (= 1 exit) s)
      (is (str/includes? err "malformed UUID") s))))

(deftest parse-rejects-non-canonical-form
  (doseq [s non-canonical-v7]
    (let [{:keys [exit out err]} (run ["parse" s])]
      (is (= 1 exit) s)
      (is (str/blank? out) s)
      (is (str/includes? err "malformed UUID") s))))

(deftest uppercase-input-accepted-and-normalized
  (let [up "0195A4C8-1234-7ABC-ABCD-0123456789AB"]
    (is (= 0 (:exit (run ["valid" up]))))
    (is (= "0195a4c8-1234-7abc-abcd-0123456789ab\n"
           (:out (run ["parse" up "--format" "uuid"]))))))

;; ----- round-trip via library -----

(deftest gen-then-parse-roundtrip
  (testing "library and CLI agree on extraction"
    (let [u-str (str/trim (:out (run ["gen"])))
          u     (java.util.UUID/fromString u-str)
          {:keys [out]} (run ["parse" u-str])
          record (edn/read-string (str/trim out))]
      (is (= u (:uuid record)))
      (is (= (uuidv7/extract-inst u) (:datetime record)))
      (is (= (vec (uuidv7/extract-counter u)) (:counter record))))))

;; ----- 0.7.3: every argument counts (Devin review, 2026-09-26) -----

(defn- fresh-v7 [] (str (uuidv7/uuidv7)))

(deftest valid-checks-every-positional
  ;; `valid <good> garbage` used to exit 0: the second argument was
  ;; silently ignored, so the predicate skipped inputs.
  (let [good (fresh-v7)]
    (is (= 1 (:exit (run ["valid" good "garbage-not-a-uuid"]))))
    (is (= 1 (:exit (run ["valid" good "00000000-0000-4000-8000-000000000000"])))
        "a v4 in second place fails too")
    (is (= 0 (:exit (run ["valid" good (fresh-v7) (fresh-v7)]))) "several good ones pass")))

(deftest parse-handles-every-positional
  (let [a (fresh-v7) b (fresh-v7)
        {:keys [exit out]} (run ["parse" a b "--format" "uuid"])]
    (is (= 0 exit))
    (is (= [a b] (str/split-lines out)) "each positional, in order"))
  (is (= 1 (:exit (run ["parse" (fresh-v7) "garbage"]))) "a bad second argument is not dropped"))

(deftest gen-refuses-positional-args
  (let [{:keys [exit err]} (run ["gen" "extra-positional"])]
    (is (= 2 exit))
    (is (str/includes? err "unexpected argument"))))

(deftest missing-flag-value-is-a-usage-error
  (doseq [args [["parse" "--input"] ["valid" "-i"] ["parse" "--format"] ["gen" "--output"]]]
    (let [{:keys [exit err]} (run args)]
      (is (= 2 exit) (pr-str args))
      (is (str/includes? err "missing value") (pr-str args)))))
