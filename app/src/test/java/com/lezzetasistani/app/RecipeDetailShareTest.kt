import com.lezzetasistani.app.model.Recipe
import com.lezzetasistani.app.model.RecipeCategory
import com.lezzetasistani.app.ui.screens.buildShareRecipeText
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeDetailShareTest {

    @Test
    fun `share text includes cocktail metadata for cocktail category`() {
        val recipe = Recipe(
            ad = "Mojito",
            aciklama = "Naneli ferah kokteyl.",
            mutfak = "Küba",
            sureDakika = 5,
            kisiSayisi = 1,
            malzemeler = listOf("45 ml beyaz rom", "6 yaprak taze nane"),
            adimlar = listOf("Naneyi hafifçe ezin ve buz ekleyin."),
            bardak = "Highball bardağı",
            susleme = "Taze nane dalı ve misket limonu",
            alkollu = true
        )

        val shared = buildShareRecipeText(RecipeCategory.KOKTEYL, recipe)
        assertTrue(shared.contains("Alkollü"))
        assertTrue(shared.contains("Highball bardağı"))
        assertTrue(shared.contains("Taze nane dalı ve misket limonu"))
    }

    @Test
    fun `share text omits cocktail metadata for yemek category`() {
        val recipe = Recipe(
            ad = "Mercimek Çorbası",
            aciklama = "Sıcak klasik çorba.",
            mutfak = "Türk",
            sureDakika = 30,
            kisiSayisi = 4,
            malzemeler = listOf("1 su bardağı kırmızı mercimek"),
            adimlar = listOf("Mercimekleri yıkayıp haşlayın.")
        )

        val shared = buildShareRecipeText(RecipeCategory.YEMEK, recipe)
        assertFalse(shared.contains("Bardak"))
        assertFalse(shared.contains("Süsleme"))
    }
}
