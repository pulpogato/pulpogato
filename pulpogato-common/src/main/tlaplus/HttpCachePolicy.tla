---- MODULE HttpCachePolicy ----
\* Two requests over one full-entry cache. Bodies, lengths, and ETags are
\* abstract values; all network responses have validators and complete bodies.
EXTENDS Naturals

InitialEntries == {"Missing", "Fresh", "Stale"}
Requests == {"FullFresh", "FullNoCache", "FullNoStore", "Full206",
             "Full304", "Range206", "RangeNoStore", "Range200"}
Bodies == {"None", "Old", "New", "Partial"}
Metadata == {"None", "Old", "New"}

VARIABLES initial, force, first, second, stage, body, length, metadata,
          fresh, served, status, network, conditional, previousBody,
          previousLength, lastRequest

TypeOK ==
    /\ initial \in InitialEntries
    /\ force \in BOOLEAN
    /\ first \in Requests
    /\ second \in Requests
    /\ stage \in 0..2
    /\ body \in Bodies
    /\ length \in 0..4
    /\ metadata \in Metadata
    /\ fresh \in BOOLEAN
    /\ served \in Bodies
    /\ status \in {0, 200, 206}
    /\ network \in BOOLEAN
    /\ conditional \in BOOLEAN
    /\ previousBody \in Bodies
    /\ previousLength \in 0..4
    /\ lastRequest \in Requests \cup {"None"}

Init ==
    /\ initial \in InitialEntries
    /\ force \in BOOLEAN
    /\ first \in Requests
    /\ second \in Requests
    /\ stage = 0
    /\ body = IF initial = "Missing" THEN "None" ELSE "Old"
    /\ length = IF initial = "Missing" THEN 0 ELSE 4
    /\ metadata = IF initial = "Missing" THEN "None" ELSE "Old"
    /\ fresh = (initial = "Fresh")
    /\ served = "None"
    /\ status = 0
    /\ network = FALSE
    /\ conditional = FALSE
    /\ previousBody = "None"
    /\ previousLength = 0
    /\ lastRequest = "None"

IsRange(request) == request \in {"Range206", "RangeNoStore", "Range200"}
IsPartial(request) == request \in {"Full206", "Range206", "RangeNoStore"}
Hit(request) == ~IsRange(request) /\ body # "None" /\ fresh /\ ~force

Next ==
    /\ stage < 2
    /\ LET request == IF stage = 0 THEN first ELSE second
           hit == Hit(request)
           hasConditional == ~IsRange(request) /\ ~hit /\ body # "None"
           notModified == request = "Full304" /\ ~hit
           partial == IsPartial(request) /\ ~hit
           invalidated == ~hit /\ (request \in {"FullNoStore", "Full206",
                                               "RangeNoStore", "Range200"})
           store == ~hit /\ request \in {"FullFresh", "FullNoCache"}
       IN
       /\ notModified => hasConditional
       /\ stage' = stage + 1
       /\ previousBody' = body
       /\ previousLength' = length
       /\ lastRequest' = request
       /\ network' = ~hit
       /\ conditional' = hasConditional
       /\ served' = IF hit \/ notModified THEN body
                     ELSE IF partial THEN "Partial" ELSE "New"
       /\ status' = IF partial THEN 206 ELSE 200
       /\ body' = IF invalidated THEN "None" ELSE IF store THEN "New" ELSE body
       /\ length' = IF invalidated THEN 0 ELSE IF store THEN 3 ELSE length
       /\ metadata' = IF invalidated THEN "None"
                      ELSE IF store \/ notModified THEN "New" ELSE metadata
       /\ fresh' = IF invalidated THEN FALSE
                   ELSE IF notModified \/ (request = "FullFresh" /\ store) THEN TRUE
                   ELSE IF store THEN FALSE ELSE fresh
    /\ UNCHANGED <<initial, force, first, second>>

RangeBypasses == stage > 0 /\ IsRange(lastRequest) => network
PartialNeverStored ==
    stage > 0 /\ status = 206 =>
        \/ /\ body = previousBody /\ length = previousLength
        \/ /\ body = "None" /\ length = 0
NotModifiedPreservesRepresentation ==
    stage > 0 /\ lastRequest = "Full304" /\ network =>
        /\ served = previousBody
        /\ body = previousBody
        /\ length = previousLength
        /\ metadata = "New"
NoStoreEvicts == stage > 0 /\ network /\ lastRequest \in {"FullNoStore", "RangeNoStore"} => body = "None"
NoCacheRevalidates == stage > 0 /\ network /\ lastRequest = "FullNoCache" => ~fresh
ForcedRevalidation == stage > 0 /\ force => network
====
