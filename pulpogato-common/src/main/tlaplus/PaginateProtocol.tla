---- MODULE PaginateProtocol ----
EXTENDS Naturals, Sequences

Modes == {"Blocking", "Reactive"}
Terminals == {"Running", "Complete", "Stopped", "Error", "Cancelled"}
PageIds == {"1", "2", "3"}
ItemIds == {"1:a", "1:b", "2:a", "2:b", "3:a", "3:b"}

VARIABLES mode, maxPages, nextPage, fetched, consumed, items, terminal, trace

vars == <<mode, maxPages, nextPage, fetched, consumed, items, terminal, trace>>

PageName(page) ==
    CASE page = 1 -> "1"
      [] page = 2 -> "2"
      [] page = 3 -> "3"

ItemName(page, item) ==
    PageName(page) \o ":" \o item

Init ==
    /\ mode \in Modes
    /\ maxPages \in 1..3
    /\ nextPage = 1
    /\ fetched = <<>>
    /\ consumed = <<>>
    /\ items = <<>>
    /\ terminal = "Running"
    /\ trace = <<>>

Fetch ==
    /\ terminal = "Running"
    /\ nextPage <= maxPages
    /\ IF mode = "Blocking"
          THEN Len(fetched) = Len(consumed)
          ELSE Len(fetched) < Len(consumed) + 2
    /\ fetched' = Append(fetched, PageName(nextPage))
    /\ nextPage' = nextPage + 1
    /\ trace' = Append(trace, "Fetch:" \o PageName(nextPage))
    /\ UNCHANGED <<mode, maxPages, consumed, items, terminal>>

Consume ==
    LET page == Len(consumed) + 1
    IN
        /\ terminal = "Running"
        /\ Len(consumed) < Len(fetched)
        /\ consumed' = Append(consumed, PageName(page))
        /\ items' = Append(Append(items, ItemName(page, "a")), ItemName(page, "b"))
        /\ terminal' = IF page = maxPages THEN "Complete" ELSE terminal
        /\ trace' = Append(trace, "Consume:" \o PageName(page))
        /\ UNCHANGED <<mode, maxPages, nextPage, fetched>>

Stop ==
    /\ terminal = "Running"
    /\ terminal' = "Stopped"
    /\ trace' = Append(trace, "Stop")
    /\ UNCHANGED <<mode, maxPages, nextPage, fetched, consumed, items>>

Error ==
    /\ terminal = "Running"
    /\ terminal' = "Error"
    /\ trace' = Append(trace, "Error")
    /\ UNCHANGED <<mode, maxPages, nextPage, fetched, consumed, items>>

Cancel ==
    /\ mode = "Reactive"
    /\ terminal = "Running"
    /\ terminal' = "Cancelled"
    /\ trace' = Append(trace, "Cancel")
    /\ UNCHANGED <<mode, maxPages, nextPage, fetched, consumed, items>>

Next == Fetch \/ Consume \/ Stop \/ Error \/ Cancel

TypeOK ==
    /\ mode \in Modes
    /\ maxPages \in 1..3
    /\ nextPage \in 1..4
    /\ fetched \in Seq(PageIds)
    /\ consumed \in Seq(PageIds)
    /\ items \in Seq(ItemIds)
    /\ terminal \in Terminals
    /\ trace \in Seq(STRING)

FetchesAreOrderedAndUnique ==
    /\ Len(fetched) = nextPage - 1
    /\ \A i \in 1..Len(fetched) : fetched[i] = PageName(i)
    /\ \A i, j \in 1..Len(fetched) : i # j => fetched[i] # fetched[j]

ConsumesAreOrdered ==
    /\ Len(consumed) <= Len(fetched)
    /\ \A i \in 1..Len(consumed) : consumed[i] = PageName(i)

ResultsPreservePageAndItemOrder ==
    /\ Len(items) = 2 * Len(consumed)
    /\ \A i \in 1..Len(consumed) :
        items[2 * i - 1] = ItemName(i, "a") /\
        items[2 * i] = ItemName(i, "b")

PageBudgetHolds == Len(fetched) <= maxPages
BlockingFetchesOnlyAfterConsume == mode = "Blocking" => Len(fetched) <= Len(consumed) + 1
ReactiveAllowsOnePageAhead == mode = "Reactive" => Len(fetched) <= Len(consumed) + 2
TerminalStateHasNoOutstandingBlockingPage ==
    terminal # "Running" /\ mode = "Blocking" => Len(fetched) <= Len(consumed) + 1
====
