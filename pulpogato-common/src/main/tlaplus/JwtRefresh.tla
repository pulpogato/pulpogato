---- MODULE JwtRefresh ----
EXTENDS Naturals, Sequences

Callers == {"A", "B", "C"}
CallerIndex(caller) ==
    CASE caller = "A" -> 1
      [] caller = "B" -> 2
      [] caller = "C" -> 3
NoOwner == "None"
Pairs == {"Token1@540", "Token2@1050", "Token2@1055", "Token3@1081"}
PairValues == Pairs \cup {NoOwner}
CallerStates == {"Ready", "Waiting", "Returned", "Failed"}
Times == {0, 510, 515, 541}

VARIABLES now, cachePair, lockOwner, attemptTime, callerStates, observations,
          observationTimes, failurePair, trace

vars == <<now, cachePair, lockOwner, attemptTime, callerStates, observations,
          observationTimes, failurePair, trace>>

SetAt(sequence, index, value) ==
    [i \in 1..Len(sequence) |-> IF i = index THEN value ELSE sequence[i]]

Expiry(pair) ==
    CASE pair = "Token1@540" -> 540
      [] pair = "Token2@1050" -> 1050
      [] pair = "Token2@1055" -> 1055
      [] pair = "Token3@1081" -> 1081

IsValid(pair, time) ==
    pair \in Pairs /\ time < Expiry(pair) - 30

TimeName(time) ==
    CASE time = 0 -> "0"
      [] time = 510 -> "510"
      [] time = 515 -> "515"
      [] time = 541 -> "541"

TimeValue(name) ==
    CASE name = "0" -> 0
      [] name = "510" -> 510
      [] name = "515" -> 515
      [] name = "541" -> 541
      [] OTHER -> 0

NewPair(time) ==
    CASE time = 510 -> "Token2@1050"
      [] time = 515 -> "Token2@1055"
      [] OTHER -> "Token3@1081"

Init ==
    /\ now = 0
    /\ cachePair = "Token1@540"
    /\ lockOwner = NoOwner
    /\ attemptTime = "None"
    /\ callerStates = <<"Ready", "Ready", "Ready">>
    /\ observations = <<NoOwner, NoOwner, NoOwner>>
    /\ observationTimes = <<NoOwner, NoOwner, NoOwner>>
    /\ failurePair = NoOwner
    /\ trace = <<>>

ReturnFresh(caller) ==
    LET index == CallerIndex(caller)
    IN
        /\ callerStates[index] = "Ready"
        /\ IsValid(cachePair, now)
        /\ callerStates' = SetAt(callerStates, index, "Returned")
        /\ observations' = SetAt(observations, index, cachePair)
        /\ observationTimes' = SetAt(observationTimes, index, TimeName(now))
        /\ trace' = Append(trace, "Return:" \o caller \o ":" \o cachePair)
        /\ UNCHANGED <<now, cachePair, lockOwner, attemptTime, failurePair>>

StartRefresh(caller) ==
    LET index == CallerIndex(caller)
    IN
        /\ callerStates[index] = "Ready"
        /\ ~IsValid(cachePair, now)
        /\ lockOwner = NoOwner
        /\ callerStates' = SetAt(callerStates, index, "Waiting")
        /\ lockOwner' = caller
        /\ attemptTime' = TimeName(now)
        /\ trace' = Append(trace, "Acquire:" \o caller)
        /\ UNCHANGED <<now, cachePair, observations, observationTimes, failurePair>>

WaitForRefresh(caller) ==
    LET index == CallerIndex(caller)
    IN
        /\ callerStates[index] = "Ready"
        /\ ~IsValid(cachePair, now)
        /\ lockOwner # NoOwner
        /\ callerStates' = SetAt(callerStates, index, "Waiting")
        /\ trace' = Append(trace, "Wait:" \o caller)
        /\ UNCHANGED <<now, cachePair, lockOwner, attemptTime, observations, observationTimes, failurePair>>

Call(caller) == ReturnFresh(caller) \/ StartRefresh(caller) \/ WaitForRefresh(caller)

ReuseAfterLock(caller) ==
    LET index == CallerIndex(caller)
    IN
        /\ callerStates[index] = "Waiting"
        /\ lockOwner = NoOwner
        /\ IsValid(cachePair, now)
        /\ callerStates' = SetAt(callerStates, index, "Returned")
        /\ observations' = SetAt(observations, index, cachePair)
        /\ observationTimes' = SetAt(observationTimes, index, TimeName(now))
        /\ trace' = Append(trace, "Reuse:" \o caller \o ":" \o cachePair)
        /\ UNCHANGED <<now, cachePair, lockOwner, attemptTime, failurePair>>

RetryRefresh(caller) ==
    LET index == CallerIndex(caller)
    IN
        /\ callerStates[index] = "Waiting"
        /\ lockOwner = NoOwner
        /\ ~IsValid(cachePair, now)
        /\ callerStates' = callerStates
        /\ lockOwner' = caller
        /\ attemptTime' = TimeName(now)
        /\ trace' = Append(trace, "Retry:" \o caller)
        /\ UNCHANGED <<now, cachePair, callerStates, observations, observationTimes, failurePair>>

Refresh ==
    LET index == CallerIndex(lockOwner)
        pair == NewPair(TimeValue(attemptTime))
    IN
        /\ lockOwner \in Callers
        /\ ~IsValid(cachePair, now)
        /\ cachePair' = pair
        /\ callerStates' = SetAt(callerStates, index, "Returned")
        /\ observations' = SetAt(observations, index, pair)
        /\ observationTimes' = SetAt(observationTimes, index, TimeName(now))
        /\ lockOwner' = NoOwner
        /\ attemptTime' = NoOwner
        /\ failurePair' = NoOwner
        /\ trace' = Append(trace, "Refresh:" \o lockOwner \o ":" \o pair)
        /\ UNCHANGED now

Fail ==
    LET index == CallerIndex(lockOwner)
    IN
        /\ lockOwner \in Callers
        /\ ~IsValid(cachePair, now)
        /\ callerStates' = SetAt(callerStates, index, "Failed")
        /\ lockOwner' = NoOwner
        /\ attemptTime' = NoOwner
        /\ failurePair' = cachePair
        /\ trace' = Append(trace, "Failure:" \o lockOwner \o ":" \o cachePair)
        /\ UNCHANGED <<now, cachePair, observations, observationTimes>>

AdvanceTime ==
    \/ /\ now = 0
       /\ now' = 510
       /\ trace' = Append(trace, "Time:510")
    \/ /\ now = 510
       /\ now' = 515
       /\ trace' = Append(trace, "Time:515")
    \/ /\ now = 515
       /\ now' = 541
       /\ trace' = Append(trace, "Time:541")
    /\ UNCHANGED <<cachePair, lockOwner, callerStates, observations,
                    attemptTime, observationTimes, failurePair>>

Next ==
    \/ \E caller \in Callers : Call(caller)
    \/ \E caller \in Callers : ReuseAfterLock(caller)
    \/ \E caller \in Callers : RetryRefresh(caller)
    \/ Refresh
    \/ Fail
    \/ AdvanceTime

TypeOK ==
    /\ now \in Times
    /\ cachePair \in Pairs
    /\ lockOwner \in Callers \cup {NoOwner}
    /\ attemptTime \in {"0", "510", "515", "541", NoOwner}
    /\ callerStates \in Seq(CallerStates)
    /\ Len(callerStates) = 3
    /\ observations \in Seq(PairValues)
    /\ Len(observations) = 3
    /\ observationTimes \in Seq({"0", "510", "515", "541", NoOwner})
    /\ Len(observationTimes) = 3
    /\ failurePair \in PairValues
    /\ trace \in Seq(STRING)

ObservedPairIsAtomic ==
    \A index \in 1..3 :
        observations[index] = NoOwner
        \/ (observations[index] \in Pairs
            /\ observationTimes[index] # NoOwner
            /\ IsValid(observations[index], TimeValue(observationTimes[index])))

FailedRefreshRetainsPair == failurePair # NoOwner => cachePair = failurePair
LockOwnerIsRefreshing ==
    (lockOwner # NoOwner => callerStates[CallerIndex(lockOwner)] = "Waiting") /\
    (lockOwner = NoOwner => attemptTime = NoOwner) /\
    (lockOwner # NoOwner => attemptTime # NoOwner)
CompletedCallHasObservation ==
    \A index \in 1..3 :
        callerStates[index] = "Returned" => observations[index] \in Pairs
RefreshPublishesKnownPair == cachePair \in Pairs
====
