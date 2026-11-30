package wiremap.cli

class MainSuite extends munit.FunSuite {

  test("the version text reads the version written by the build") {
    assert(Main.versionText.startsWith("wiremap "), Main.versionText)
    assertNotEquals(Main.versionText, "wiremap dev")
  }
}
