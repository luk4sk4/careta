package app.careta.core

/** The names [Swapper] knows, and the ones it gives. The first lists are the commonest in Spain, and the English ones a person is likely to write. */
internal object People {
    private fun set(s: String) = s.split(' ', '\n').filterTo(HashSet()) { it.isNotEmpty() }

    private val women = set("""maría carmen ana isabel laura cristina marta lucía paula sara elena pilar raquel dolores rosa teresa andrea alba josefa patricia julia irene nuria mercedes silvia sofía claudia rocío antonia francisca mónica
        beatriz carla sonia alicia marina susana sandra natalia miriam angela ángela yolanda daniela inés margarita inmaculada eva verónica amparo martina concepción lidia carolina encarnación lorena celia ángeles victoria nerea noelia gloria catalina esther ester adriana
        consuelo emilia alejandra ainhoa olga aurora esperanza gabriela blanca emma luisa magdalena manuela juana ainara luz vanesa vanessa rebeca estefanía estela virginia leire tamara diana elisa jimena valeria valentina noa vega carlota berta helena itziar maite nieves
        soledad matilde araceli milagros asunción clara lola paloma macarena begoña arantxa amaia montserrat montse jessica jennifer fátima aitana triana ariadna candela olivia abril chloe remedios trinidad rosario purificación vera iris cayetana gema leticia miren ane nora
        belén almudena guadalupe ximena camila fernanda gisela judith ruth tania mar paz sol cruz conchi loli mari mary emily sarah jessica ashley elizabeth linda barbara jennifer margaret susan karen nancy lisa betty helen sandra donna carol sharon michelle kimberly amanda
        melissa deborah stephanie rebecca anna emma grace olivia charlotte sophie hannah lucy chloe katie jane kate alice rachel ola agnieszka katarzyna magda ewa""")
    private val men = set("""antonio manuel josé jose francisco david juan javier daniel carlos jesús alejandro miguel rafael pedro pablo ángel sergio fernando jorge luis alberto álvaro diego adrián adrian raúl raul enrique ramón vicente iván ivan rubén ruben óscar oscar andrés joaquín santiago
        eduardo víctor mario roberto jaime marcos ignacio alfonso salvador ricardo jordi emilio hugo guillermo gabriel julián julio tomás agustín josep gonzalo samuel félix joan gregorio lucas martín nicolás cristian sebastián césar ismael isaac héctor alfredo domingo
        mateo mohamed ahmed felipe xavier rodrigo iker leo aitor borja marc pau unai asier mikel jon ander iñaki íñigo gorka eric bruno darío arturo esteban saúl abel gerardo lorenzo mariano eugenio fermín germán bernardo benito teodoro nacho paco pepe kike quique manolo curro
        álex alex omar aarón abraham moisés noé izan enzo thiago biel nil ferran sergi gerard oriol arnau lluís carles valentín ezequiel fabián matías maximiliano axel elías justo león santi james john robert michael william david richard joseph thomas charles christopher matthew anthony mark donald
        steven paul andrew joshua kenneth kevin brian george edward ronald timothy jason jeffrey ryan jacob gary nicholas eric jonathan stephen larry justin scott brandon benjamin samuel frank gregory raymond alexander patrick jack dennis jerry tyler aaron henry peter adam harry oliver charlie
        lukas piotr krzysztof andrzej tomasz paweł michał marcin jakub wojciech""")
    val last = set("""garcía garcia rodríguez rodriguez gonzález gonzalez fernández fernandez lópez lopez martínez martinez sánchez sanchez pérez perez gómez gomez martín jiménez jimenez hernández hernandez ruiz díaz diaz moreno muñoz álvarez alvarez romero gutiérrez gutierrez alonso navarro torres
        domínguez dominguez ramos vázquez vazquez ramírez ramirez gil serrano morales molina suárez suarez blanco castro delgado ortega ortiz marín rubio núñez nuñez medina sanz castillo iglesias cortés garrido santos guerrero lozano cano cruz méndez mendez flores prieto herrera peña león márquez
        marquez cabrera gallego calvo vidal campos reyes vega fuentes carrasco díez aguilar caballero nieto santana vargas pascual giménez gimenez herrero hidalgo montero lorenzo santiago benítez benitez durán arias mora ferrer carmona ibáñez ibañez soler crespo román pastor soto sáez saez velasco
        moya soriano esteban parra bravo gallardo rojas pardo merino franco lara espinosa izquierdo rivas casado rivera silva camacho arroyo redondo luque vera rey galán otero montes ríos sierra segura carrillo marcos martí soria mendoza smith johnson williams brown jones miller davis wilson
        anderson taylor thomas jackson white harris thompson robinson walker wright hill green adams baker nelson carter mitchell roberts turner phillips campbell parker evans edwards collins""")
    /** People and surnames that are also words. */
    val words = set("""rosa pilar mar luz paz sol ángel ángeles concepción victoria consuelo dolores rocío alba esperanza mercedes soledad milagros nieves blanca aurora gloria remedios encarnación trinidad cruz rosario asunción purificación clara marina lucía marcos justo león leo domingo salvador
        inmaculada vera iris vega candela abril paloma lola santiago jesús gema belén mark grace jack frank hope mari nil sol bruno mora curro pau ana sara marc jon ola ane leticia carol eva
        moreno romero ramos torres molina blanco castro delgado rubio castillo iglesias garrido santos guerrero lozano cano flores prieto herrera peña cabrera gallego calvo campos reyes fuentes carrasco caballero nieto pascual herrero hidalgo montero arias crespo pastor soto moya bravo gallardo rojas pardo
        merino franco izquierdo rivas casado arroyo redondo rey galán otero montes ríos sierra segura carrillo marín cortés soler parra silva white green brown hill baker walker parker carter""")
    val between = set("de del la las los y i da do dos van von der")
    /** With a capital, but not part of a name. */
    val never = set("""el la los las un una unos unas y e o u que pero si no yo tú te me se le lo mi tu su es está he ha hola buenas buenos gracias saludos atentamente querido querida estimado estimada señor señora don doña por para con sin en de del al a ante como cuando donde quien porque también además
        the a an and or but if i you he she it we they my your his her is are was has have hi hello dear thanks regards best this that what when where who why how dni nie nif iban email teléfono tel móvil dirección phone address id calle avenida plaza
        monday tuesday wednesday thursday friday saturday sunday january february march april may june july august september october november december lunes martes miércoles jueves viernes sábado domingo""")

    /** What may follow a name typed without capitals. */
    val after = set("vivo quiero quería tengo trabajo estudio necesito soy busco escribo estoy voy llevo and live want need work study from")

    val newWomen = listOf("Ainhoa", "Noelia", "Jimena", "Lorena", "Tamara", "Yolanda", "Estela", "Miriam", "Carlota", "Berta", "Leire", "Nerea", "Adriana", "Silvia", "Irene", "Elisa", "Rebeca", "Natalia", "Inés", "Helena")
    val newMen = listOf("Gonzalo", "Rubén", "Óscar", "Adrián", "Íñigo", "Héctor", "Arturo", "Germán", "Fermín", "Darío", "Ismael", "Rodrigo", "Tomás", "Alfredo", "Julián", "Samuel", "Borja", "Félix", "Ernesto", "Bernardo")
    val newLast = listOf("Olmedo", "Cebrián", "Salcedo", "Galván", "Quesada", "Villalba", "Montalvo", "Requena", "Beltrán", "Zamorano", "Escribano", "Baeza", "Aranda", "Valverde", "Peralta", "Cuesta", "Barroso", "Lozoya", "Andújar", "Tejedor", "Miralles", "Bermejo", "Palomares", "Arellano")
    val invented = listOf("Nubaria", "Velmira", "Corvalia", "Dorsena", "Talvia", "Ombrela", "Zarquia", "Melvora", "Brintia", "Falcoria", "Lundara", "Pervela", "Sondria", "Trevania", "Quelmar", "Ardovia")
    val streets = listOf("calle del Ejemplo", "calle de la Muestra", "calle de la Prueba", "calle del Borrador", "calle del Supuesto", "calle de la Ficción")
    val towns = listOf("Villamuestra", "Ejemplar del Río", "Pruebas de la Sierra", "Villaficticia", "Supuesto del Campo")

    fun given(w: String) = w.lowercase().let { it in women || it in men }
    fun woman(w: String) = w.lowercase().let { if (it in women || it in men) it in women else it.endsWith("a") }
    fun more(n: Int) = if (n == 0) "" else "${'A' + (n - 1) % 26}".lowercase()
}
