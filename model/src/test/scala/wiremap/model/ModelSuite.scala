package wiremap.model

class ModelSuite extends munit.FunSuite {

  test("an empty model equals another empty model") {
    assertEquals(Model(), Model())
  }
}
