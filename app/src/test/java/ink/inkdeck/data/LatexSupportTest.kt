package ink.inkdeck.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** T039：LaTeX 图片名解析、PNG/SVG 互换与公式源码查找。 */
class LatexSupportTest {

    private val png = "latex-ef30b3f4141c33a5bf7044b0d1961d3399c05d50.png"
    private val svg = "latex-ef30b3f4141c33a5bf7044b0d1961d3399c05d50.svg"

    @Test
    fun recognizesAnkiLatexImageNames() {
        assertTrue(LatexSupport.isLatexImage(png))
        assertTrue(LatexSupport.isLatexImage(svg))
        assertFalse(LatexSupport.isLatexImage("latex-preview.png"))
        assertFalse(LatexSupport.isLatexImage("image.png"))
        assertFalse(LatexSupport.isLatexImage("latex-abc.gif"))
    }

    @Test
    fun swapsExtensionForTheSameFormula() {
        assertEquals(svg, LatexSupport.alternateName(png))
        assertEquals(png, LatexSupport.alternateName(svg))
        assertNull(LatexSupport.alternateName("image.png"))
        assertNull(LatexSupport.alternateName("image.jpg"))
        assertTrue(LatexSupport.isSvg(svg))
        assertFalse(LatexSupport.isSvg(png))
    }

    @Test
    fun findsFormulaSourceByDirectOrAlternateName() {
        val sources = mapOf(png to "x^2 + y^2")
        assertEquals("x^2 + y^2", LatexSupport.formulaFor(png, sources))
        // ExtractLatex 按 latex_svg 只给一种扩展名；另一扩展名的引用也能降级显示源码。
        assertEquals("x^2 + y^2", LatexSupport.formulaFor(svg, sources))
        assertNull(LatexSupport.formulaFor("latex-0000.png", sources))
    }
}
