---- MODULE CacheInvalidation ----
\* A transaction may defer puts and ordinary evictions, while an immediate
\* eviction also clears the visible entry. No new writes follow invalidation.
EXTENDS Naturals

VARIABLES phase, visible, pendingPut, pendingEvict

TypeOK ==
    /\ phase \in 0..3
    /\ visible \in BOOLEAN
    /\ pendingPut \in BOOLEAN
    /\ pendingEvict \in BOOLEAN

Init ==
    /\ phase = 0
    /\ visible \in BOOLEAN
    /\ pendingPut = FALSE
    /\ pendingEvict = FALSE

Next ==
    \/ /\ phase = 0
       /\ phase' = 1
       /\ pendingPut' = TRUE
       /\ UNCHANGED <<visible, pendingEvict>>
    \/ /\ phase = 1
       /\ phase' = 2
       /\ visible' = FALSE
       /\ pendingEvict' = TRUE
       /\ UNCHANGED pendingPut
    \/ /\ phase = 2
       /\ phase' = 3
       /\ visible' = IF pendingEvict THEN FALSE ELSE pendingPut \/ visible
       /\ pendingPut' = FALSE
       /\ pendingEvict' = FALSE

InvalidationSurvivesCommit == phase \in {2, 3} => ~visible
====
