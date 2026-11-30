package wiremap.model

/**
  * What changed from a base model to a head model. Items are matched by id: a node, data entry or group by its id, an edge by the node it
  * starts from, its kind and its target, a rule by its clauses. Comments, line numbers and the order of lists are not compared. Added and
  * changed items keep the head's order, removed ones the base's.
  *
  *   - `nodes`: a node changes when its kind, name, tech (`on`) or presence does. Its edges are in `edges`.
  *   - `edges`: an edge changes when it becomes or stops being planned, or its `via` or the data it carries change.
  *   - `carried`: each data entry an edge carries, including those of edges added or removed whole.
  *   - `data`: a data entry changes when its schema, sensitivity or `from` list does.
  *   - `groups`: a group changes when its members or the groups it holds do.
  *   - `members`: each node a group names, including those of groups added or removed whole.
  *   - `rules`: rules added or removed.
  */
final case class ModelDiff(
  nodes: Changes[Node],
  edges: Changes[EdgeOf],
  carried: AddedRemoved[Carried],
  data: Changes[DataEntry],
  groups: Changes[Group],
  members: AddedRemoved[Membership],
  rules: AddedRemoved[Rule]
) {

  def isEmpty: Boolean =
    nodes.isEmpty && edges.isEmpty && carried.isEmpty && data.isEmpty && groups.isEmpty && members.isEmpty && rules.isEmpty
}

/**
  * The items of one sort that the head adds, that it removes, and that it keeps under the same id but changes.
  */
final case class Changes[A](added: List[A], removed: List[A], changed: List[Changed[A]]) {

  def isEmpty: Boolean = added.isEmpty && removed.isEmpty && changed.isEmpty
}

/**
  * The items of one sort that the head adds and that it removes, for items with nothing to compare beyond their key, so that none can change.
  */
final case class AddedRemoved[A](added: List[A], removed: List[A]) {

  def isEmpty: Boolean = added.isEmpty && removed.isEmpty
}

/**
  * An item as the base has it and as the head has it.
  */
final case class Changed[A](base: A, head: A)

/**
  * An edge with the node it starts from.
  */
final case class EdgeOf(source: NodeId, edge: Edge)

/**
  * A data entry carried by an edge, which its node, kind and target identify.
  */
final case class Carried(source: NodeId, kind: EdgeKind, target: NodeId, data: DataId)

/**
  * A node that a group names as a member.
  */
final case class Membership(group: GroupId, node: NodeId)
