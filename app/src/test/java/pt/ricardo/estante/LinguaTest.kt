package pt.ricardo.estante

import org.junit.Assert.assertEquals
import org.junit.Test

class LinguaTest {
    @Test
    fun adivinha() {
        assertEquals("en", SpeechText.language("It was a bright cold day in April, and the clocks were striking thirteen. Winston Smith, his chin nuzzled into his breast in an effort to escape the vile wind, slipped quickly through the glass doors of Victory Mansions, though not quickly enough to prevent a swirl of gritty dust from entering along with him.").language)
        assertEquals("pt", SpeechText.language("Era uma vez um rapaz que morava numa aldeia perto do rio. Todos os dias ia com o pai para o campo, e quando chegava a noite contava à mãe o que tinha visto. Ela ouvia-o sempre com muita atenção, mas não dizia nada.").language)
        assertEquals("es", SpeechText.language("En un lugar de la Mancha, de cuyo nombre no quiero acordarme, no ha mucho tiempo que vivía un hidalgo de los de lanza en astillero, adarga antigua, rocín flaco y galgo corredor. Una olla de algo más vaca que carnero, salpicón las más noches, duelos y quebrantos los sábados.").language)
    }
}
