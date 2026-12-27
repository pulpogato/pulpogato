---- MODULE CacheBodyLifecycle ----
\* Bounded lifecycle model for streamed full-response caching. Reactive
\* cancellation or an error can trigger cleanup's second body subscription;
\* that subscription must not commit a body whose first subscription failed.
EXTENDS Naturals, Sequences

Adapters == {"Reactive", "Blocking"}
Scenarios == {"Short", "ExactLimit", "Overflow", "ReadError", "ErrorDuringCleanup",
              "CancelDuringCleanup"}
Bodies == {"01", "0123", "01234", "012"}

BodyFor(s) ==
    CASE s = "Short" -> "01"
      [] s = "ExactLimit" -> "0123"
      [] s = "Overflow" -> "01234"
      [] s \in {"ReadError", "ErrorDuringCleanup", "CancelDuringCleanup"} -> "012"

VARIABLES adapter, scenario, stage, body, returnedBody, bodyLength,
          bodyComplete, cancelled, subscriptions, committed

BindingTypeOK ==
    /\ adapter \in Adapters
    /\ scenario \in Scenarios
    /\ stage \in 0..2
    /\ body \in Bodies
    /\ returnedBody \in {"", "0", "01", "0123", "01234"}
    /\ bodyLength \in 0..5
    /\ bodyComplete \in BOOLEAN
    /\ cancelled \in BOOLEAN
    /\ subscriptions \in 0..2
    /\ committed \in BOOLEAN

ValidCase(a, s) ==
    /\ (s \notin {"CancelDuringCleanup", "ErrorDuringCleanup"} \/ a = "Reactive")
    /\ s \in Scenarios

Init ==
    /\ adapter \in Adapters
    /\ scenario \in Scenarios
    /\ ValidCase(adapter, scenario)
    /\ stage = 0
    /\ body = BodyFor(scenario)
    /\ returnedBody = ""
    /\ bodyLength = Len(body)
    /\ bodyComplete = FALSE
    /\ cancelled = FALSE
    /\ subscriptions = 0
    /\ committed = FALSE

ReadBody ==
    /\ stage = 0
    /\ stage' =
        IF (adapter = "Reactive" /\ scenario \in {"CancelDuringCleanup", "ErrorDuringCleanup"})
        THEN 1 ELSE 2
    /\ subscriptions' = 1
    /\ cancelled' = (adapter = "Reactive" /\ scenario = "CancelDuringCleanup")
    /\ bodyComplete' = (scenario \notin {"ReadError", "ErrorDuringCleanup", "CancelDuringCleanup"})
    /\ committed' = (bodyComplete' /\ bodyLength <= 4)
    /\ returnedBody' =
        IF bodyComplete' THEN body
        ELSE IF adapter = "Reactive" THEN (IF cancelled' THEN "0" ELSE "01")
        ELSE ""
    /\ UNCHANGED <<adapter, scenario, body, bodyLength>>

CleanupSubscription ==
    /\ stage = 1
    /\ adapter = "Reactive"
    /\ scenario \in {"CancelDuringCleanup", "ErrorDuringCleanup"}
    /\ stage' = 2
    /\ subscriptions' = 2
    /\ bodyComplete' = TRUE
    /\ committed' = FALSE
    /\ UNCHANGED <<adapter, scenario, body, bodyLength, cancelled, returnedBody>>

Next == ReadBody \/ CleanupSubscription

OnlyCompleteBodiesCommit == committed => bodyComplete
SizeLimitHolds == committed => bodyLength <= 4
OverflowIsNotCached == scenario = "Overflow" => ~committed
FailedOrCancelledReadIsNotCached ==
    scenario \in {"ReadError", "ErrorDuringCleanup", "CancelDuringCleanup"} => ~committed
CleanupCannotCommitIncompleteBody ==
    stage = 2 /\ scenario \in {"CancelDuringCleanup", "ErrorDuringCleanup"} =>
        /\ subscriptions = 2
        /\ bodyComplete
        /\ ~committed
ExactLimitCanCommit == scenario = "ExactLimit" /\ stage = 2 => committed
ReturnedBodyIsSourcePrefix ==
    returnedBody = "" \/ SubSeq(body, 1, Len(returnedBody)) = returnedBody
OverflowPreservesEveryByte == scenario = "Overflow" /\ stage = 2 => returnedBody = body
====
