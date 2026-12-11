---- MODULE RestOverrides ----
EXTENDS Naturals

CONSTANT DeleteFirst
VARIABLES base, deletion, addition, stage, result, login

\* A four-shape projection of thing.owner, with login as an independent sibling.
BaseShapes == {"MissingOwner", "MissingType", "PlainType", "OldEnum"}
Init ==
    /\ base \in BaseShapes
    /\ deletion \in {"Keep", "Delete"}
    /\ addition \in {"Skip", "Add"}
    /\ stage = 0
    /\ result = base
    /\ login = (base # "MissingOwner")

DeleteEnum(shape) ==
    IF deletion = "Delete" /\ shape \in {"OldEnum", "NewEnum"}
    THEN "PlainType" ELSE shape

AddEnum(shape) ==
    IF addition = "Add" /\ shape # "OldEnum"
    THEN "NewEnum" ELSE shape

Next ==
    /\ UNCHANGED <<base, deletion, addition, login>>
    /\ IF stage = 2 THEN UNCHANGED <<stage, result>>
       ELSE /\ stage' = stage + 1
            /\ result' = IF (stage = 0) = DeleteFirst
                         THEN DeleteEnum(result) ELSE AddEnum(result)

PreserveSibling == login = (base # "MissingOwner")
DeletionDoesNotCreateParent ==
    DeleteFirst /\ stage = 1 /\ base = "MissingOwner" => result = "MissingOwner"

ExpectedResult ==
    CASE addition = "Add" /\ (base # "OldEnum" \/ deletion = "Delete") -> "NewEnum"
      [] base = "OldEnum" /\ deletion = "Delete" /\ addition = "Skip" -> "PlainType"
      [] OTHER -> base

FinalShape == stage = 2 => result = ExpectedResult
====
