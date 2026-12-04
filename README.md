# Virtual ER

Virtual ER is a Java simulation of a hospital emergency department. Walk-in
patients register at Reception and wait for one of three triage nurses, while
ambulance patients go directly to the wing that handles their complaint. The ER
dashboard follows both routes from registration to the final outcome, including
any time spent waiting for a cubicle.

## Compile and run

You only need JDK 21 or later to run the simulation. Open a terminal in the
project directory and compile the Java files into an `out` directory, which
each process will use when it starts.

```sh
mkdir -p out
javac -d out src/*.java
```

Run the next three commands in separate terminals, all from the project
directory. Start ER first and wait for its dashboard to appear, then start
Triage and wait for its listening message before launching Reception. A wide
terminal makes it easier to see all six dashboard columns at once.

```sh
java -cp out ER
java -cp out Triage
java -cp out Reception demo/patients.csv
```

The demo file starts with 12 head injuries and follows them with 16 ankle
sprains. You should see patients waiting for a nurse first, then patients
entering limbo as the five Majors cubicles and ten Minors cubicles fill up.
The dashboard shows both the time in the current stage and the total time
since registration. One real second represents one simulated minute, so
allow several minutes for the last patients to finish.

Once Reception has accepted Avery Example, send the two fever patients and
try the duplicate booking in a fourth terminal. Avery's second booking uses
the same name and birth date, so it returns `DUPLICATE` while the first visit
is active. Reception loads the entire CSV before sending registrations.

```sh
java -cp out Ambulance "Jules Road" 1992-01-02 "Fever"
java -cp out Ambulance "Kerry Road" 1992-01-03 "Fever"
java -cp out Ambulance "Avery Example" 1990-01-01 "Fever"
```

When a walk-in patient is visibly waiting in Majors limbo, send Blake and
note both visit IDs. In the final transition log, check that the older
waiting patient begins investigation before Blake.

```sh
java -cp out Ambulance "Blake Road" 1992-01-01 "Head Injury"
```

To enter patients by hand, start a fresh ER and Triage and run
`java -cp out Reception` without a filename. Enter one patient per line, with
the name, date of birth and complaint in double quotes. Reception reports
invalid lines and continues, so you can enter a corrected record on the next
line. The supported complaints are `Chest Pain`, `Head Injury`, `Ankle Sprain`
and `Fever`.

```text
"John Smith", "2001-10-13", "Head Injury"
"Riley Jones", "1997-02-20", "Ankle Sprain"
```

When you have finished typing, send EOF with Ctrl+D on Linux or macOS, or
Ctrl+Z followed by Enter on Windows. Triage finishes the assessments already
in its queue before telling ER that there are no more walk-in patients to
hand over. Ambulances can still arrive while ER finishes the remaining visits.
Once the last visit has an outcome, ER prints the final dashboard, followed
by the transition log and a summary of patient counts, mean journey times
and time spent in limbo.

To see both sides of shutdown, use the head injury example on its own.
After EOF, wait for Triage to exit while John is still under investigation.
Run the command below and look for `ACCEPTED`. Repeat it after ER returns
to the shell and look for the connection error.

```sh
java -cp out Ambulance "Jules Road" 1992-01-02 "Fever"
```

## Architecture

Reception reads UTF-8 input and waits for a reply to each registration.
Triage forwards the registration to ER before putting the assessment in its
work queue, which is why a patient can appear on the dashboard even when all
three nurses are busy. The nurses share one persistent connection to ER, so
each request holds the connection through the write, flush and read. Once
ER has acknowledged the start of an assessment, the nurse releases the
connection and spends the simulated assessment time independently of the
other nurses.

An Ambulance process opens a connection for one booking. Since both arrival
routes register patients with ER, it can check the same index of active names
and birth dates before issuing a visit ID. Once a visit has ended, a patient
with the same details can register again and receive a new ID.

ER accepts connections on its main thread, uses virtual threads to handle
those connections, and schedules investigation completions on a worker pool.
A single lock protects the visit records, the active patient index, both wing
queues and the decision to close. Each wing uses an `ArrayDeque`, with arrivals
added at the back and the oldest waiting patient taken from the front when a
cubicle is released. The dashboard takes a snapshot under the same lock once
a second and renders it after releasing the lock, so terminal output can
continue without holding up admissions.

### Socket protocol

Triage listens on loopback TCP port `53031` and ER listens on `53030`. The
programs exchange newline-terminated UTF-8 messages with tab-separated fields.
Commands are case-sensitive, and each patient payload gives the name, date of
birth and complaint in that order. A rejected request returns `ERROR` followed
by an explanation.

| Route | Request | Successful response |
| --- | --- | --- |
| Reception to Triage | `PATIENT` plus payload | `ACCEPTED` and visit ID, or `DUPLICATE` |
| Reception to Triage | `END` | `OK` after triage finishes |
| Triage to ER | `TRIAGE` | `OK` to open a session |
| Triage to ER | `REGISTER` plus payload | `ACCEPTED` and visit ID, or `DUPLICATE` |
| Triage to ER | `START` or `HANDOFF` plus visit ID | `OK` |
| Triage to ER | `DONE` | `OK` |
| Ambulance to ER | `AMBULANCE` plus payload | `ACCEPTED` and visit ID, or `DUPLICATE` |

The event log records wall-clock timestamps so each transition can be placed
in order, while durations use a monotonic clock. Journey time runs from
registration to outcome, and the mean for each wing includes completed visits.
The limbo total adds up the waiting time of individual patients across both
wings, including periods when several patients were waiting at once.

## Limitations and reflection

Each run supports one Reception session and one Triage session. If the intake
connection breaks before the session ends, the run can end early. Visit history
and event logs stay in memory until ER reports the results, so redirect the ER
output to a file if you want to inspect the snapshots and final report after
the terminal closes. Treatment durations and outcomes that use random draws
can vary between runs of the same demo.

The part of the design worth looking at during the demo is what happens when
a cubicle becomes free. If releasing it and taking the next patient from the
queue were separate operations, a new ambulance arrival could take the space
ahead of a patient who had already been waiting. Keeping both operations under
the same lock makes the ordering explicit in the code. The transition log is
easier to check than the dashboard for this case because a completion and the
next admission can both happen between two dashboard refreshes.
