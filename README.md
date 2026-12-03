# Virtual ER

Virtual ER simulates a hospital emergency department. Reception registers walk-in
patients, three nurses perform triage, and ambulance arrivals go straight to the
appropriate wing. ER shows the progress of every visit in a live terminal table.

## Compile and run

From the project directory, use JDK 21 or later. No dependencies are required.

```sh
mkdir -p out
javac -d out src/*.java
```

Run each of these commands in a separate terminal, in the order shown. Wait for
each server to print its startup message before starting the next process.

```sh
java -cp out ER
java -cp out Triage
java -cp out Reception demo/patients.csv
```

Use a wide terminal for ER so all six columns fit. At one real second per
simulated minute, the demo takes several minutes to drain.

With Reception running, use another terminal to send some ambulance arrivals.
The final command tries to book someone already registered by Reception. Run it
soon after the intake messages appear to see the duplicate response.

```sh
java -cp out Ambulance "Blake Road" 1992-01-01 "Head Injury"
java -cp out Ambulance "Jules Road" 1992-01-02 "Fever"
java -cp out Ambulance "Kerry Road" 1992-01-03 "Fever"
java -cp out Ambulance "Avery Example" 1990-01-01 "Fever"
```

The demo file contains 12 head injuries followed by 16 ankle sprains. Watch for
patients waiting for a nurse, then for both Majors and Minors to use limbo. An
ambulance patient may take a free cubicle before a walk-in completes triage.
Once a patient joins a wing's queue, each subsequent arrival waits behind them.

For interactive intake, start a fresh ER and Triage, then run Reception without
a filename. Enter one patient per line and use Ctrl+D on Linux or macOS to
signal EOF. On Windows, use Ctrl+Z followed by Enter.

```text
"John Smith", "2001-10-13", "Head Injury"
"Riley Jones", "1997-02-20", "Ankle Sprain"
```

The four supported complaints are `Chest Pain`, `Head Injury`, `Ankle Sprain`,
and `Fever`. Reception reports invalid lines and continues. At EOF, Triage
finishes its queued assessments and then tells ER it has finished. ER accepts
ambulances until Triage has finished and every accepted visit has an outcome.
The final dashboard is followed by transition logs and summary statistics.

## Architecture

- **Reception** has one intake thread. It reads UTF-8 CSV from a file or standard
  input and waits for a reply to each registration.
- **Triage** has one intake thread and a fixed pool of three nurses. The pool
  queues work after registration, so waiting patients appear in the ER
  dashboard even while all nurses are busy. The nurses share a persistent socket
  to ER. A synchronized request method holds the connection through a complete
  write, flush, and read, keeping replies paired with their requests. Nurses
  spend their simulated assessment time outside that method.
- **Ambulance** opens a short-lived connection for one patient. Both arrival
  routes share ER's active identity index, so matching full names and birth
  dates identify duplicates during an active visit.
- **ER** accepts connections on its main thread, uses virtual threads for socket
  handling, and schedules the end of each investigation on a worker pool. A
  single lock guards the visit map, identity index, wing queues, and closure
  decision. Each wing uses an `ArrayDeque` for FIFO admission. Completion
  releases a cubicle and assigns it to the oldest waiting patient in the same
  critical section. A separate thread renders immutable dashboard snapshots once
  a second.

### Socket protocol

Triage listens on loopback TCP port `53031` and ER on `53030`. The protocol
uses UTF-8 lines with tab-separated fields. A patient payload contains a name,
birth date, and condition. Commands are case-sensitive.

| Route | Request | Successful response |
| --- | --- | --- |
| Reception to Triage | `PATIENT` plus payload | `ACCEPTED` and visit ID, or `DUPLICATE` |
| Reception to Triage | `END` | `OK` after triage finishes |
| Triage to ER | `TRIAGE` | `OK` to open a session |
| Triage to ER | `REGISTER` plus payload | `ACCEPTED` and visit ID, or `DUPLICATE` |
| Triage to ER | `START` or `HANDOFF` plus visit ID | `OK` |
| Triage to ER | `DONE` | `OK` |
| Ambulance to ER | `AMBULANCE` plus payload | `ACCEPTED` and visit ID, or `DUPLICATE` |

A rejected request receives `ERROR` and a short explanation. The clock uses
monotonic elapsed time for durations and wall-clock timestamps for the event log.
Journey totals run from registration to outcome. Mean journey times use completed
visits, and the limbo total sums waiting time across both wings.

## Limitations and reflection

The simulation uses one Reception session and one Triage session per run. Visit
history and logs stay in memory until ER prints its final report. A process
failure during intake can end the run early. Simulated durations and eligible
outcomes vary between runs. Redirected dashboard output contains successive
snapshots for inspecting transitions after a run.

The most important synchronization choice is to handle cubicle release and
reassignment together. Splitting those operations would give a new arrival a
chance to take a space while someone was already waiting. Keeping the three
nurses outside that lock during their timers allows assessments to overlap.
The event log makes both choices visible because it shows the order of
assessments, admissions, and completions even when transitions happen between
dashboard refreshes.
