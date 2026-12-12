module RestOverrides

// Shape records only the owner and type nodes and their enum.
abstract sig Shape {}
abstract sig Base extends Shape {}
one sig MissingOwner, MissingType, PlainType, OldEnum extends Base {}
one sig NewEnum extends Shape {}

abstract sig Deletion {}
one sig Keep, Delete extends Deletion {}
abstract sig Addition {}
one sig Skip, Add extends Addition {}

fun dropEnum[shape: Shape, deletion: Deletion]: one Shape {
  (deletion = Delete and shape in OldEnum + NewEnum) => PlainType else shape
}

fun putEnum[shape: Shape, addition: Addition]: one Shape {
  (addition = Add and shape != OldEnum) => NewEnum else shape
}

fun result[base: Shape, deletion: Deletion, addition: Addition]: one Shape {
  putEnum[dropEnum[base, deletion], addition]
}

pred login[base: Shape] { base != MissingOwner }

pred expected[base: Shape, deletion: Deletion, addition: Addition, output: Shape] {
  (output = NewEnum) iff (addition = Add and (base != OldEnum or deletion = Delete))
  (output = PlainType) iff
    ((base = OldEnum and deletion = Delete and addition = Skip) or
     (base = PlainType and addition = Skip))
  (output = OldEnum) iff (base = OldEnum and deletion = Keep)
  (output = MissingType) iff (base = MissingType and addition = Skip)
  (output = MissingOwner) iff (base = MissingOwner and addition = Skip)
}

assert FinalShape {
  all base: Base, deletion: Deletion, addition: Addition |
    expected[base, deletion, addition, result[base, deletion, addition]]
}

assert AddBeforeDelete {
  all base: Base, deletion: Deletion, addition: Addition |
    expected[base, deletion, addition, dropEnum[putEnum[base, addition], deletion]]
}

check FinalShape for 5 expect 0
check AddBeforeDelete for 5 expect 1
run ReplacesExistingEnum { result[OldEnum, Delete, Add] = NewEnum } for 5 expect 1
run Export {} for 5 expect 1
