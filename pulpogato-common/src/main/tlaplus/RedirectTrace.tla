---- MODULE RedirectTrace ----
\* Bounded redirect protocol shared by the reactive and blocking adapters.
EXTENDS Naturals, Sequences

Methods == {"GET", "POST", "PUT", "HEAD"}
Scenarios == {"FiveHops", "CrossOrigin", "Rewrite301", "Rewrite302",
              "Rewrite303", "Preserve307", "Preserve308",
              "RelativeQuery", "EffectivePort"}
Phases == {"Send", "Respond", "Decide", "Release", "Done"}
Origins == {"Original", "Other"}
Statuses == {"200", "301", "302", "303", "307", "308"}
Locations == {"new", "?page=2", "https://api.github.com:443/repos/new",
              "https://downloads.example.com/new"}

VARIABLES scenario, initialMethod, method, phase, hops, currentUri, origin,
          status, location, targetUri, responseOpen, bodyPresent, bodyHeaders,
          requestMethods, requestUris, requestBodies, requestBodyHeaders,
          responseStatuses, responseLocations, responseTargets, released

TypeOK ==
    /\ scenario \in Scenarios
    /\ initialMethod \in Methods
    /\ method \in Methods
    /\ phase \in Phases
    /\ hops \in 0..5
    /\ currentUri \in STRING
    /\ origin \in Origins
    /\ status \in Statuses
    /\ location \in Locations
    /\ targetUri \in STRING
    /\ responseOpen \in BOOLEAN
    /\ bodyPresent \in BOOLEAN
    /\ bodyHeaders \in BOOLEAN
    /\ requestMethods \in Seq(Methods)
    /\ requestUris \in Seq(STRING)
    /\ requestBodies \in Seq({"true", "false"})
    /\ requestBodyHeaders \in Seq({"true", "false"})
    /\ responseStatuses \in Seq(Statuses)
    /\ responseLocations \in Seq(Locations)
    /\ responseTargets \in Seq(STRING)
    /\ released \in Seq({"Closed"})

InitialUri == "https://api.github.com/repos/old"

StatusFor(s, count) ==
    CASE s = "FiveHops" -> "302"
      [] s = "CrossOrigin" -> "302"
      [] s = "RelativeQuery" /\ count = 0 -> "302"
      [] s = "EffectivePort" /\ count = 0 -> "302"
      [] s = "Rewrite301" /\ count = 0 -> "301"
      [] s = "Rewrite302" /\ count = 0 -> "302"
      [] s = "Rewrite303" /\ count = 0 -> "303"
      [] s = "Preserve307" /\ count = 0 -> "307"
      [] s = "Preserve308" /\ count = 0 -> "308"
      [] OTHER -> "200"

LocationFor(s) ==
    CASE s = "CrossOrigin" -> "https://downloads.example.com/new"
      [] s = "RelativeQuery" -> "?page=2"
      [] s = "EffectivePort" -> "https://api.github.com:443/repos/new"
      [] OTHER -> "new"

TargetFor(s, uri) ==
    CASE s = "CrossOrigin" -> "https://downloads.example.com/new"
      [] s = "RelativeQuery" -> "https://api.github.com/repos/old?page=2"
      [] s = "EffectivePort" -> "https://api.github.com:443/repos/new"
      [] OTHER -> "https://api.github.com/repos/new"

Rewrite(statusValue, oldMethod) ==
    IF (statusValue = "303" /\ oldMethod # "HEAD")
        \/ (statusValue \in {"301", "302"} /\ oldMethod = "POST")
    THEN "GET" ELSE oldMethod

WillFollow ==
    /\ status \in {"301", "302", "303", "307", "308"}
    /\ origin = "Original"
    /\ hops < 5

Init ==
    /\ scenario \in Scenarios
    /\ initialMethod \in Methods
    /\ method = initialMethod
    /\ phase = "Send"
    /\ hops = 0
    /\ currentUri = InitialUri
    /\ origin = "Original"
    /\ status = "200"
    /\ location = "new"
    /\ targetUri = InitialUri
    /\ responseOpen = FALSE
    /\ bodyPresent = TRUE
    /\ bodyHeaders = TRUE
    /\ requestMethods = <<>>
    /\ requestUris = <<>>
    /\ requestBodies = <<>>
    /\ requestBodyHeaders = <<>>
    /\ responseStatuses = <<>>
    /\ responseLocations = <<>>
    /\ responseTargets = <<>>
    /\ released = <<>>

Send ==
    /\ phase = "Send"
    /\ phase' = "Respond"
    /\ requestMethods' = Append(requestMethods, method)
    /\ requestUris' = Append(requestUris, currentUri)
    /\ requestBodies' = Append(requestBodies, IF bodyPresent THEN "true" ELSE "false")
    /\ requestBodyHeaders' = Append(requestBodyHeaders, IF bodyHeaders THEN "true" ELSE "false")
    /\ UNCHANGED <<scenario, initialMethod, method, hops, currentUri, origin,
                    status, location, targetUri, responseOpen, bodyPresent,
                    bodyHeaders, responseStatuses, responseLocations,
                    responseTargets, released>>

Respond ==
    /\ phase = "Respond"
    /\ status' = StatusFor(scenario, hops)
    /\ location' = LocationFor(scenario)
    /\ targetUri' = TargetFor(scenario, currentUri)
    /\ origin' = IF scenario = "CrossOrigin" THEN "Other" ELSE "Original"
    /\ responseOpen' = TRUE
    /\ phase' = "Decide"
    /\ responseStatuses' = Append(responseStatuses, StatusFor(scenario, hops))
    /\ responseLocations' = Append(responseLocations, LocationFor(scenario))
    /\ responseTargets' = Append(responseTargets, TargetFor(scenario, currentUri))
    /\ UNCHANGED <<scenario, initialMethod, method, hops, currentUri,
                    bodyPresent, bodyHeaders, requestMethods, requestUris,
                    requestBodies, requestBodyHeaders, released>>

Follow ==
    /\ phase = "Decide"
    /\ WillFollow
    /\ method' = Rewrite(status, method)
    /\ bodyPresent' = IF method' = method THEN bodyPresent ELSE FALSE
    /\ bodyHeaders' = IF method' = method THEN bodyHeaders ELSE FALSE
    /\ currentUri' = targetUri
    /\ hops' = hops + 1
    /\ phase' = "Release"
    /\ UNCHANGED <<scenario, initialMethod, origin, status, location,
                    targetUri, responseOpen, requestMethods, requestUris,
                    requestBodies, requestBodyHeaders, responseStatuses,
                    responseLocations, responseTargets, released>>

Release ==
    /\ phase = "Release"
    /\ responseOpen
    /\ responseOpen' = FALSE
    /\ released' = Append(released, "Closed")
    /\ phase' = "Send"
    /\ UNCHANGED <<scenario, initialMethod, method, hops, currentUri, origin,
                    status, location, targetUri, bodyPresent, bodyHeaders,
                    requestMethods, requestUris, requestBodies,
                    requestBodyHeaders, responseStatuses, responseLocations,
                    responseTargets>>

Stop ==
    /\ phase = "Decide"
    /\ ~WillFollow
    /\ phase' = "Done"
    /\ UNCHANGED <<scenario, initialMethod, method, hops, currentUri, origin,
                    status, location, targetUri, responseOpen, bodyPresent,
                    bodyHeaders, requestMethods, requestUris, requestBodies,
                    requestBodyHeaders, responseStatuses, responseLocations,
                    responseTargets, released>>

Next == Send \/ Respond \/ Follow \/ Release \/ Stop

BoundedHopCount == hops <= 5
AtMostSixRequests == Len(requestMethods) <= 6
EveryRequestStaysOnOrigin ==
    \A i \in 1..Len(requestUris) :
        requestUris[i] # "https://downloads.example.com/new"
CloseBeforeFollowingRequest == phase = "Send" /\ hops > 0 => ~responseOpen
EveryFollowClosesIntermediate ==
    Len(released) = IF phase = "Release" THEN hops - 1 ELSE hops
RewriteDropsBodyAndHeaders ==
    \A i \in 2..Len(requestMethods) :
        requestMethods[i] # requestMethods[i - 1] =>
            requestBodies[i] = "false" /\ requestBodyHeaders[i] = "false"
SameMethodPreservesBody ==
    \A i \in 2..Len(requestMethods) :
        requestMethods[i] = requestMethods[i - 1] =>
            requestBodies[i] = requestBodies[i - 1] /\
            requestBodyHeaders[i] = requestBodyHeaders[i - 1]
RedirectMethodRewriteIsCorrect ==
    \A i \in 2..Len(requestMethods) :
        requestMethods[i] = Rewrite(responseStatuses[i - 1], requestMethods[i - 1])
StopsAfterFiveRedirects == phase = "Done" /\ scenario = "FiveHops" => hops = 5
====
