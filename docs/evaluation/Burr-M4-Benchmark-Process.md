# Burr tokenizer benchmarks on the shared M4 Max

**Timing is paused until Larry authorizes a window.** His machine lockdown and measurement protocol v2 take precedence over this process and every evaluation document. Reserve the whole window, including idle periods. Keep release qualification and EI evidence separate. Give Larry the actual host release time for EI even if the campaign stops early.

Apply the [commission](Burr-M4-Evaluation.md), [Addendum 01 on implementation provenance](Burr-M4-Evaluation-Addendum-01.md), [Addendum 02 on measurement reliability](Burr-M4-Evaluation-Addendum-02.md), [candidate inventory](Burr-Tokenizer-Provenance.json) and [scoring formats](../../bench/evaluation/FORMAT.md) together. Start with an unscored pilot, then screen qualified candidates. Confirm any proposed improvement in a fresh authorized window.

These SHA-256 values identify the host instructions reviewed on 16 December 2026 under `../split-work/tools/`. At each window, read the current versions, archive their bytes and bind the actual digests to the plan. Reconcile changes with Larry's current procedure before proceeding.

| Host file | SHA-256 at review |
| --- | --- |
| `HOST-GUIDE-FOR-BURR-BENCHMARKS.md` | `c3194bae661b87c30fb108d4cb1fe69fdbb7abf25ff1febd3e94e22e24c9ff78` |
| `MEASUREMENT-PROTOCOL.md` | `0cab1cc0a9539f3871f6345c640b04f5382ba58bc9a8d0a276b07955fecb71a5` |
| `cpu-idle-thresholds.json` | `9bc68499f5326cacf7ca1008181bac4d8902a35756d0cf97acd242f50c869c29` |

## What we will compare

Seven implementations can enter the Llama comparison. Eight Burr experiments bring the exact-ID track to 15 candidates. Two learned tokenizers bring the total to **17 potential candidates**. The other two inventory entries are the shared Llama definition and the deferred Byte Latent Transformer model study. Repeated baselines and A/A runs reuse existing candidates.

| Implementation | Studies | What it establishes |
| --- | --- | --- |
| Native llama.cpp | E0–E4 | Ordered-ID reference, native latency and frozen Llama vocabulary for E4 |
| Burr full encoding | E0–E3 | Qualified Java baseline |
| Historical ExpressoInference | E0 | Previous Java cost if the verified build runs independently of Burr |
| JTokkit | E0, E1, E3 | Independent Java implementation with Llama parameters |
| tiktoken | E0, E1, E3 | Python binding to the Rust implementation with Llama ranks |
| Hugging Face Tokenizers | E2, E3 | Compatible CPU and corpus implementation |
| Gigatoken | E3 | Ordered-document throughput |

Record eligibility for every candidate. A missing binary, unsupported profile or failed parity check reduces the number timed. Give the exact reason and keep unmeasured candidates in the report.

## Decide what fits

Larry sets the Toronto start and hard stop and coordinates all other sessions. Record both with date and UTC offset, the approved activities, the owner and the handoff recipient. Reserve time for cleanup. During Burr's window other sessions pause builds, tests, timing, GPU work and pushes. A free lock alone grants no window. EI Gate E has its own method review and go after handoff.

1. **E0 first.** At 4K and 32K, compare native llama.cpp with full Burr. Pair each eligible historical EI, JTokkit and tiktoken build separately with native and with Burr. Use distinct workloads for repeated prompts and previously unseen, length-matched corpus inputs. Limit each claim to the cache conditions tested. Keep the [T0.4 single-encode measurements](../../qualification/t0/README.md#prepare-the-two-t04-timing-processes) distinct from warm E0. The existing T0.4 commands time historical EI only.
2. **E4 when the baseline and approved corpus are ready.** Give this screen priority once both exist. Fit ordinary byte BPE and SuperBPE with matched training bytes, vocabulary budgets, controls and splits. Freeze the transition rule on development data. Require exact byte recovery for all three encoders on identical held-out documents. Report token savings against both ordinary BPE and frozen Llama, memory, latency, per-domain regressions and grouped uncertainty.
3. **E1 returning sessions.** Replay the same 32 turns at each starting depth. Compare full re-encodes with Burr restart at a proven boundary and Burr widening with fallback. Charge prefix search, retries and complete output materialization. Record bytes revisited, fallback causes and worst turn.
4. **E2 CPU strategies.** Run the [Java 25 comparison](#java-25-comparison). Keep separate single-change experiments for short-piece scanning, compact pair tables and ASCII splitting. The reference already checks whole pieces. Only count a distinct lookup implementation as an additional experiment. Include compatible Hugging Face results and reuse relevant E0 comparisons.
5. **E3 corpus throughput.** Preserve document boundaries and order. Run one worker, then 2, 4, 8 and the physical core count with equal total concurrency budgets. Report input MB/s, IDs/s, elapsed batch time and peak memory.

### Java 25 comparison

Compare these three modes on both E0 input classes and depths within E2. Repeat on ordered E3 documents for training throughput. Give each implementation, route and build its own provenance record. Use the same native Java 25 distribution, heap, collector, warm-up, operation boundaries, input snapshots and worker budget. Count the cost of returning caller-owned IDs. Keep the historical EI and JTokkit implementations independent.

| Candidate | Mode | Purpose |
| --- | --- | --- |
| `burr-full` | `REFERENCE` | Qualified scalar JAR and A/A baseline |
| `burr-java25-scalar` | `SCALAR` | Primitive output and pair tables, byte-range whole-piece lookup, packed merge heap, reusable scratch and ASCII class table |
| `burr-java25-vector` | `VECTOR` | Same optimized path with preferred-width Vector API classification for ASCII blocks |

Pair each research mode against full Burr and native llama.cpp. Also pair scalar directly against vector with identical class hashes and JVM options, resolving the vector module on both sides for this isolation test. The plain scalar run separately proves portability. Attribute only the scalar-to-vector difference to the classifier. The combined scalar experiment measures the whole implementation. Use one-change comparisons for individual optimization claims.

Use [E2Encoder](../../bench/evaluation/java25/E2Encoder.java) per worker and permitted input scope. Construct outside warm timing. Scratch for requests over 256 KiB of UTF-8 is temporary. Include retained tables, the reference fallback and peak workspace in memory results. Report bytes allocated per operation, GC, peak RSS and latency tails. Check JIT compilation and actual emitted SIMD instructions in a separate diagnostic pass before claiming hardware acceleration. Keep compact object headers, alternate collectors and memory-mapped storage as separate experiments if evaluated.

The [vector classifier](../../bench/evaluation/java25/VectorClasses.java) hands mixed blocks and tails to the scalar classifier. Splitting and merge order span the whole input. Requests with special parsing use the qualified reference. Capture `coverage()` deltas outside each interval and report vector and scalar code points, lane width and full reference calls. A zero-vector run supplies fallback evidence only. Check the pinned native suite, both ledgers, 119 snapshots, holdout, output ownership, equal-rank ties and mixed-script boundaries before and after warming. Apply all pilot and confirmation requirements below.

For the untimed Java replay, the authorized controller passes the shared lock descriptor through `pass_fds` and runs the following command from the Burr root. Use a fresh private output directory and the [T0 inputs](../../qualification/t0/README.md). Java files use manual four-space formatting and tests use `*Test.java`. The [replay driver](../../bench/evaluation/java25/verify.py) verifies pinned inputs, compiles into the private directory and runs [E2ParityTest](../../bench/evaluation/java25/E2ParityTest.java) in three fresh JVMs. Only the vector replay resolves `jdk.incubator.vector`. Retain the logs and artifact hashes with the pilot.

```sh
python3 -B bench/evaluation/java25/verify.py --model "$EXPRESSO_GGUF" \
  --engine-jar "$EI_JAR" --kernels-jar "$KERNELS_JAR" --out "$E2_PRIVATE_OUTPUT"
```

### Proposed timing budget

Where the host protocol leaves order open, shuffle balanced ABBA and BAAB blocks with a recorded seed and rotate candidates across the window. A is the baseline and B is the candidate. Each letter is a fresh process with the same operation count. The illustration assumes 12 blocks per pair and a 90-second cooldown. Freeze the actual values after the pilot. A change of cooldown requires fresh controls and a new comparison.

| E0 scope for one cache mode | Pair and depth combinations | Fresh processes | Minimum cooldown plus 5-second idle samples |
| --- | ---: | ---: | ---: |
| One pair at one depth | 1 | 48 | 1 h 16 min |
| A/A and native versus Burr at both depths | 4 | 192 | 5 h 04 min |
| All five eligible E0 implementations at both depths, including A/A | 16 | 768 | 20 h 16 min |

The two cache modes double these illustrative lower bounds if each uses the same schedule. A/A is diagnostic. These totals exclude the other pilot checks, setup, parity, warm-up, process runtime, idle retries, restoration and confirmation. Report an updated estimate from the pilot before the long run. Queue comparisons that cannot fit.

## Unattended recovery

Use a single foreground command for an authorized overnight reservation. The [supervisor](../../bench/evaluation/overnight.py) manages a bounded series of independent windows. Its read-only preflight waits for AC power, five minutes without keyboard, trackpad or Touch ID input, and low background activity before acquiring the lock. The supervisor reserves the last 30 minutes for handoff and never starts a window that cannot fit the supplied minimum duration. Specify the return date with an explicit UTC offset.

The supervisor requires a reviewed local window driver. The driver must accept `--out` and `--cutoff` (Unix seconds), handle termination, perform the full lockdown and restoration below, and run its own fresh pilot and evidence gate. It must record measurements only inside its assigned directory. The supervisor starts it under EI’s lock helper and `caffeinate`. Do not pass a tokenizer executable or an individual measurement script as the driver.

```sh
python3 -B bench/evaluation/overnight.py --driver "$BURR_WINDOW_DRIVER" \
  --out "$NEW_PRIVATE_DIRECTORY" --return-by "$RETURN_BY_WITH_OFFSET" \
  --minimum-seconds "$MINIMUM_WINDOW_SECONDS" --attempts "$AUTHORIZED_WINDOW_COUNT"
```

The driver returns 0 only on completion. After ending a failed campaign and restoring the host, it may return 71 for a registered idle failure, 72 for a display wake or 73 for power loss. Preserve the failed check and its diagnostics. The supervisor verifies marker absence, lock release, runner identities and five distinct listeners before waiting two minutes and checking readiness for a fresh window. All other errors stop automatic recovery. A failed host check or a foreign marker always requires investigation. Never reuse samples, A/A controls or approvals of a plan from an interrupted window.

Display events count from the end of a settling minute with the display off, before the first process. An unattended driver may review its own pilot only by acceptance rules frozen before the window opens. Record those rules, their observed values and any dropped workload with the evidence, and state in the report that the review was automatic.

The registered idle check fails closed when macOS `top` prints an impossible CPU figure, seen on 16 December as `-15331305`. This says nothing about the host. The driver may rerun the unmodified check up to four times for that error alone and must keep each failed record. A busy verdict still ends the window, and every timed process still requires a registered pass.

Each scored interval must span several garbage collections or charge them at their steady rate. A single 64-request batch placed exactly one collection in every 4K `REFERENCE` interval and none in the 32K ones on 16 December. The driver now warms for 16 batches and sums the next 48.

Watch `history.jsonl` and the per-window `controller.log` files. Create `STOP` in the private output directory to request cleanup. Test scheduling and recovery with `python3 -B bench/evaluation/test_overnight.py` before the reservation. These tests use a simulated host and leave launch services, power settings and locks untouched. Follow the existing four-space Python style and `test_*.py` naming convention.

## Claim the host for the entire window

Use one foreground controller for setup within the window, every cooldown, every measurement and restoration. The OS lock coordinates participating GPU clients. The marker covers EI tools that check it. Other CPU work requires the agreed pause and independent process checks.

1. Inspect `/usr/sbin/lsof /tmp/dynamis-gpu-benchmark.lock`, the marker and `ps -axo pid,etime,%cpu,command`. If a window, Java job, llama.cpp, MLX, build or benchmark is already active, leave it alone and coordinate with Larry. Never delete the lock file. Recheck the authorized time after lock acquisition because EI's helper can wait.
2. Launch the reviewed controller under the shared helper from the Burr root. The command below is a template. `BURR_DRIVER` denotes the campaign controller and `BURR_PLAN` its private schedule. The supplied scoring utility and T0.4 single-process commands cannot serve as the controller.

   ```sh
   python3 ../ExpressoInference/scripts/with-benchmark-lock.py -- \
     /usr/bin/caffeinate -i -s python3 "$BURR_DRIVER" "$BURR_PLAN"
   ```

3. First run `bash ../split-work/tools/require_wake_assertion.sh`. Verify the inherited `DYNAMISGPU_BENCHMARK_LOCK_FD` identifies the shared lock and keep it open through cleanup. Use the helper's normal Python import path. Avoid reacquiring the lock in children.
4. Run `python3 -I ../split-work/tools/require_timemachine_idle.py`. Require automatic backups off and no active backup. Confirm AC power with `pmset -g batt` and High Power mode with `pmset -g` (`powermode 2`). Stop on a failed or unreadable check.
5. In a Python `try/finally`, exclusively create `../split-work/phase3/timing-window-active` with one line giving “Burr session”, purpose, unique run ID and start time. Save its identity. Refuse an existing marker. Check ownership again before each launch.
6. Require `/usr/bin/pgrep -f 'bin/Runner[.]Worker'` to exit 1. Exit 0 means a job is running and any other status means the probe failed. Record the initial runner state. In each directory below `~/actions-runner/` run `./svc.sh stop` after rechecking for workers. Track each service affected, including partial failures.

   - `expresso`
   - `nnjava`
   - `dynamis-ml-kernels`
   - `dynamisgpu`
   - `nnjava-bridge`

7. Verify `launchctl list` has no `actions.runner` service, and check again for workers, listeners and other sessions' workloads. Stop on any conflict. Use Python for guards and capture each return code immediately. Use the system `/usr/bin/pgrep` and bracketed patterns in a script file to avoid self-matches.

## Prepare a comparison inside the window

Use an isolated research checkout on the authorized Mac. Keep private inputs, raw IDs, paths, local manifests and logs in a fresh private evidence directory outside Git.

1. Verify the native arm64 M4 Max, 128 GB, Java 25, actual binaries, source revisions and options. Use `sh bench/evaluation/mac-info.sh` and the [pinned qualification manifest](../../qualification/t0/manifest.json). Verify the original GGUF and both source-to-CSV reconstructions. Preserve the two-encode assembly at 32K. Stop an affected workload on any discrepancy.
2. Check every exact candidate against native llama.cpp before and after warm-up on the pinned suite, both prompts, all 119 snapshots in 23 sessions and the holdout. Replay the two interleave sessions separately and alternately, and reverse control policies on identical text. Compare counts, every ID, control positions and available decoded bytes. Retain the first mismatch privately. Test the scorer's negative controls and reject swapped artifacts, changed profiles and mixed cells.
3. Freeze candidate records and hash their exact bytes. Verify the binaries actually loaded, options and profiles against those records. Keep `input_sha256` common across implementations for the same input and policy. Bind E4 to all three records and the sealed holdout. Keep training and encoding costs separate.

## Qualify the harness before scoring

Use the same lockdown and per-process procedure below for all timed diagnostics. Label every pilot observation and keep its chronology out of the scored sample. Save the raw evidence and a review for each check.

| Check | Evidence required to proceed |
| --- | --- |
| Native ledgers and parity | Both EI CSV reconstructions and the complete before/after checks above. Verify every timed path's actual output outside the interval. Use sealed-holdout byte recovery for E4. |
| Negative controls | Reproduce [the known arithmetic](../../bench/evaluation/FORMAT.md#local-negative-controls) in both orders. Mutate a disposable ID, remove a row, flip the digest, change a policy and profile, substitute an artifact and mix cells. Each must fail at the appropriate check. Retain failures and their diagnostics. |
| Timer | Use monotonic elapsed time. Consume every result and complete lazy conversion and worker joins inside the timer. Compare an empty harness and two batch sizes. If overhead can explain the proposed saving, increase the batch and repeat. Never subtract estimated overhead. |
| Stability | Check JIT, warm-up, sustained slow states and drift separately. Use equivalent Java 25 settings for Burr and JTokkit. Include tiktoken binding costs and owned ID conversion. Exclude count-only calls. |
| A/A | Run the identical Burr build in both positions through the real path with equivalent starting states and warm-up. Cover latency and corpus throughput. Inspect chronological and order effects. Report median signed saving, median absolute saving and range. Investigate position bias or excessive noise before interpreting differences. Repeat after material harness changes and in the confirmation window. |
| Wall time | Estimate remaining blocks from observed durations including startup, warm-up, idle checks and cooldown. Include retries and cleanup. Give Larry the estimate before the long run. |

Freeze the claim, workload, depth or worker budget, timer boundaries, ownership, cache state, expected EI or NNJava benefit and primary metric. Record minimum useful saving in real units, acceptable p95 and memory costs, A/A noise measure and uncertainty method. Leave unknown limits explicitly unset. Freeze the harness and scorer revisions, host, protocol, options, both candidate digests, operation count, warm-up, canaries, discards, stability rules, order, seed, exclusions, retry cap and stopping point. The manifest's exact byte hash is `cell_sha256`.

Before the controller launches a scored E0–E3 process, require the [offline evidence check](../../bench/evaluation/FORMAT.md#pilot-evidence-and-replay) to pass for the frozen plan. Revalidate loaded identities and current host conditions at launch. A failed check stops the affected comparison. Retain failed attempts, repair the cause and requalify before scoring.

## Run one measurement

1. Recheck the deadline, lock, marker, power, wake assertion, runner state and competing work. Capture the host covariates. Wait the frozen cooldown, then run `pmset displaysleepnow` inside the window.
2. Immediately before each launch run `python3 -I ../split-work/tools/require_cpu_idle.py --out "$IDLE_FILE"` with a unique output path. Require exit 0 and a recorded v2 pass. The registered check allows at most 20% of one core per process averaged over five seconds and a one-minute load of 3.0. It retries every 10 seconds for up to 180 seconds. On failure stop the campaign, retain the offending process and proceed to cleanup.
3. Launch exactly one scheduled measurement in a fresh process. Within it, load one resident tokenizer per worker, warm up, reset the history and measure prepared input through usable owned IDs. Exclude startup, loading, IPC, disk access and diagnostic logging. Check the process status, actual output and parity. Keep cold measurements separate.
4. Check for power changes, sleep, display wake, CI activity or overlapping work. Stop immediately on lost isolation and follow Larry's recovery procedure. Reject only whole blocks under the frozen criteria. Log every rejection and replacement. Retain valid slow runs, GC and fallbacks. Stop at the frozen limit even if inconclusive.
5. Append each attempt to a private chronology with unique window, process instance and pair IDs. Retain raw outputs, failed checks, idle reports and partial blocks. Record `measurement_protocol` as `v2` in `environment.json` with start and end times, cooldown, `sw_vers`, JDK, binary and JAR hashes, flags, CPU and thermal state, seed, process order and each idle result. Seal completed files by digest. Use fresh paths for retries and derived reports.

## Restore the host and hand off

On success, deadline, failure or interruption, stop launching work and reap Burr's own children. Run cleanup in `finally` while still holding the lock. Handle termination signals through that same path.

1. Remove only the marker whose identity and contents still match this window. Preserve a foreign marker and report the conflict.
2. Restore the runners Burr stopped, using `./svc.sh start` in each runner directory. Attempt every restoration even after one fails. Verify the five services in `launchctl list` and five distinct listener PIDs from `/usr/bin/pgrep -f 'bin/Runner[.]Listener'`. If interrupted during setup, reconcile with the recorded initial state. Report any discrepancy.
3. Exit the controller and verify Burr has released the lock. After a crash, inspect the holder, marker, child processes and runner state before recovery. Resolve uncertain ownership with Larry.
4. Tell Larry the actual start and release times with Toronto offset, completed and deferred comparisons, any failed check, marker state, runner count and lock release. Flag incomplete cleanup immediately. EI uses the end time for scheduling and awaits Larry's separate go.

## Confirm independently and report

Treat screening as exploratory. Select and freeze a primary candidate, comparator, workload and metric before the next authorized window. For multiple formal claims, predeclare the family and multiplicity adjustment. Repeat lockdown, A/A and fresh paired observations. Report windows separately. Never pool screen and confirmation data.

Use [Score.java](../../bench/evaluation/Score.java) with the original TSV formats and [regenerate the paired table](../../bench/evaluation/FORMAT.md#pilot-evidence-and-replay) from archived evidence. Verify the regenerated bytes against the saved report. Show the overall distribution before state breakdowns. Compute p95 from individual operations in an identified pass. Report EI time saved per request or conversation and NNJava elapsed time on the same corpus. Separate native and Burr baselines. Keep E4 source-group compression and round trips outside the exact-ID ranking.

Summarize within each process pair before making independent inferences. Repeated operations amortize overhead. For one preselected latency claim, the optional Addendum 02 interval uses sorted pair medians 3 and 10 of 12 independent pairs. Identify unresolved dependence or drift as descriptive. A/A spread measures noise separately from uncertainty.

Reject failed exact-profile claims. Mark unavailable cases unmeasured with the reason and resumption command. Defer small, order-dependent, reversed or inconclusive effects. Without agreed limits, report estimates and leave adoption open. Advance for engineering review only after independent replication when the lower bound exceeds the minimum useful saving and predeclared noise measure, and tail and memory costs meet their limits. Retain the reviewed decision, provenance, plan, chronology, exclusions, raw evidence and regeneration command.
