package ar.melocoton.assistant.domain

/** The 20 fixed ideas shown when the assistant cannot answer, and as inspiration (RF-70, DI-257). Plain data: the teacher can replace them. */
val SEED_IDEAS: List<Idea> = listOf(
    Idea(
        title = "Cuenco con borde irregular",
        description = "Partí de una bola del tamaño de una naranja y abrila con el pulgar, girando y pellizcando parejo hasta lograr paredes de medio centímetro. Dejá el borde ondulado, como sale de los dedos.",
        technique = Technique.PINCH,
    ),
    Idea(
        title = "Taza chica sin asa",
        description = "Pellizcá una bola chica hasta formar un vaso de café de unos 8 cm de alto. Alisá el interior con una esponja húmeda y rehundí apenas la base para que apoye firme.",
        technique = Technique.PINCH,
    ),
    Idea(
        title = "Portavelas calado",
        description = "Hacé un cuenco por pellizco y apoyalo boca abajo. En dureza de cuero, calá formas chicas con un sacabocados para que la luz se filtre.",
        technique = Technique.PINCH,
    ),
    Idea(
        title = "Pájaro hueco",
        description = "Uní dos cuencos de pellizco por el borde para formar una esfera hueca, hacele un agujero para que salga el aire y modelá el pico y la cola agregando trocitos de barro.",
        technique = Technique.PINCH,
    ),
    Idea(
        title = "Plato hondo en molde de yeso",
        description = "Presioná una lámina de barro sobre un molde de yeso con forma de cuenco y emparejá el borde con una esteca. Desmoldá cuando el barro se separe solo.",
        technique = Technique.MOLD,
    ),
    Idea(
        title = "Fuente con textura de hojas",
        description = "Antes de apoyar el barro en el molde, pasá el rodillo sobre unas hojas para que queden impresas en la cara interior de la fuente.",
        technique = Technique.MOLD,
    ),
    Idea(
        title = "Juego de cuencos apilables",
        description = "Usá moldes de tres tamaños para hacer cuencos que entren uno dentro del otro. Cuidá que el espesor sea parecido en los tres.",
        technique = Technique.MOLD,
    ),
    Idea(
        title = "Bandeja ovalada con patas",
        description = "Formá una bandeja sobre un molde ovalado y, en dureza de cuero, pegale tres bolitas como patas, rayando y barbotinando las uniones.",
        technique = Technique.MOLD,
    ),
    Idea(
        title = "Maceta con chorizitos a la vista",
        description = "Levantá una maceta con chorizitos parejos y dejalos visibles por fuera; alisá solo el interior para que queden bien unidos. No te olvides del agujero de drenaje.",
        technique = Technique.COIL,
    ),
    Idea(
        title = "Jarrón de cuello angosto",
        description = "Subí las paredes con chorizitos, abriendo hacia la panza y cerrando hacia el cuello. Dejá orear un poco entre tramos para que la pieza no se desplome.",
        technique = Technique.COIL,
    ),
    Idea(
        title = "Panera en espiral",
        description = "Enrollá un chorizito largo en espiral plana para la base y seguí subiendo en espiral para las paredes, uniendo cada vuelta por dentro.",
        technique = Technique.COIL,
    ),
    Idea(
        title = "Vasija con borde trenzado",
        description = "Armá la vasija con chorizitos alisados y terminá el borde con dos chorizitos trenzados, pegados con barbotina.",
        technique = Technique.COIL,
    ),
    Idea(
        title = "Caja con tapa",
        description = "Cortá planchas en dureza de cuero, biselá los cantos, rayá y barbotiná las uniones y reforzalas con un chorizito fino por dentro. Hacé una tapa con pestaña que encastre.",
        technique = Technique.SLAB,
    ),
    Idea(
        title = "Taza cilíndrica con asa",
        description = "Envolvé una plancha alrededor de un tubo forrado con papel, uní la costura en bisel y pegale una base. Sumale un asa hecha con una tira de plancha.",
        technique = Technique.SLAB,
    ),
    Idea(
        title = "Florero triangular",
        description = "Uní tres planchas rectangulares iguales por los cantos y cerrá con una base triangular. Podés texturar las planchas antes de armarlo.",
        technique = Technique.SLAB,
    ),
    Idea(
        title = "Bolsillo de pared para flores secas",
        description = "Uní dos planchas curvadas por los costados y la base para formar un bolsillo, con un agujero arriba para colgarlo.",
        technique = Technique.SLAB,
    ),
    Idea(
        title = "Escultura tallada",
        description = "Partí de un bloque macizo, dale forma golpeándolo con una paleta de madera y tallá con esteca y vaciador. Ahuecalo desde abajo para que las paredes no pasen de un centímetro y medio.",
        technique = Technique.BLOCK,
    ),
    Idea(
        title = "Salero con forma de piedra",
        description = "Tallá un bloque chico con forma de piedra redondeada y vaciá el interior con un vaciador, dejando una abertura lateral para la cuchara.",
        technique = Technique.BLOCK,
    ),
    Idea(
        title = "Portalápices facetado",
        description = "Cortá las caras de un bloque con un alambre para lograr facetas y vaciá el centro con un vaciador hasta dejar paredes parejas.",
        technique = Technique.BLOCK,
    ),
    Idea(
        title = "Animal tallado y ahuecado",
        description = "Modelá la forma general de un animal en un bloque, cortalo al medio con un alambre, ahuecá las dos mitades y volvé a unirlas con barbotina. Dejá un agujero de ventilación.",
        technique = Technique.BLOCK,
    ),
)
