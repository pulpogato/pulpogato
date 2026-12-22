---- MODULE PatchFieldPresence ----
\* Checks that a nullable REST PATCH field stays omitted, explicitly null,
\* or populated after decoding the request, editing the sibling archived flag,
\* and encoding it again.
\* OmitBecomesNull demonstrates how treating an omitted field as null changes the request.

EXTENDS Naturals

CONSTANT PreserveMissing
VARIABLES input, archived, stage, field, editedArchived, output

OwnerInputs == {"Missing", "JsonNull", "Object"}

BindingTypeOK ==
    /\ input \in OwnerInputs
    /\ archived \in BOOLEAN
    /\ stage \in 0..3
    /\ field \in {"Unread", "NotSet", "Null", "Value"}
    /\ editedArchived \in BOOLEAN
    /\ output \in {"Missing", "JsonNull", "Object", "Unwritten"}

Decode(wire) ==
    CASE wire = "Missing" -> IF PreserveMissing THEN "NotSet" ELSE "Null"
      [] wire = "JsonNull" -> "Null"
      [] wire = "Object" -> "Value"

Encode(state) ==
    CASE state = "NotSet" -> "Missing"
      [] state = "Null" -> "JsonNull"
      [] state = "Value" -> "Object"

Init ==
    /\ input \in OwnerInputs
    /\ archived \in BOOLEAN
    /\ stage = 0
    /\ field = "Unread"
    /\ editedArchived = archived
    /\ output = "Unwritten"

Next ==
    /\ UNCHANGED <<input, archived>>
    /\ CASE stage = 0 ->
            /\ stage' = 1
            /\ field' = Decode(input)
            /\ UNCHANGED <<editedArchived, output>>
         [] stage = 1 ->
            /\ stage' = 2
            /\ editedArchived' = ~archived
            /\ UNCHANGED <<field, output>>
         [] stage = 2 ->
            /\ stage' = 3
            /\ output' = Encode(field)
            /\ UNCHANGED <<field, editedArchived>>
         [] OTHER -> UNCHANGED <<stage, field, editedArchived, output>>

PreservePatchIntent == stage = 3 => output = input
ApplySiblingEdit == stage >= 2 => editedArchived # archived
====
