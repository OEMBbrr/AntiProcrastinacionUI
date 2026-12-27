# Plan de Actualización: Modo Lista y Optimizaciones del Planificador Diaro

Este documento recopila las instrucciones clave para la siguiente fase de desarrollo de la extensión y la app de Android.

## 1. Modo Lista (Kanban / List-style)
- **Concepto:** Activar una vista organizada donde los nodos dejan de estar flotando libremente.
- **Independencia por dispositivo:** El estado del modo (Libre o Lista) debe guardarse y funcionar de manera independiente en cada plataforma (PC vs Android).
- **En la Extensión (PC):**
  - Los cajones se comportarán como listas verticales fijas.
  - Se bloqueará el movimiento libre bidimensional.
  - El orden de los cajones solo se podrá modificar de izquierda a derecha.
  - El contenido interno de los cajones se ordenará de arriba hacia abajo.
- **En Android:**
  - Los cajones se mostrarán en orden apilado/vertical (scrolleo de arriba hacia abajo).
  - Esto evitará que se cree un entorno gigante hacia los lados que sea difícil de navegar en una pantalla pequeña.

## 2. Refinamiento de la Interfaz (Extensión)
- **Botón de Cambio de Modo:**
  - Mejorar estéticamente los bordes para que se vean pulcros y acordes al diseño.
  - Arreglar su funcionalidad para que reorganice y muestre correctamente los cajones al ser activado.

## 3. Corrección de Proporciones y Tamaños (Sincronización PC <-> Android)
- **El Problema:** Actualmente, si el contenido de un cajón hace que se vuelva "extenso" en PC, pero en Android el texto se ajusta diferente y queda más "compacto", la posición relativa de los cajones de abajo crea espacios vacíos enormes en Android, o huecos diminutos en PC.
- **La Solución:** Hay que sincronizar la forma en la que se calculan/fijan las alturas de los cajones para que las proporciones del entorno sean idénticas. Si se hace grande en uno, debe ser igual de grande en el otro, manteniendo la separación perfecta.

## 4. Nuevo Sistema de Colisiones 
- **Extensión (PC):**
  - Los cajones NO deben poder superponerse.
  - *Deslizamiento Suave:* Cuando un cajón colisione contra otro, el choque no debe detener el movimiento bruscamente. El cajón arrastrado debe "resbalar" por los bordes del obstáculo.
- **App de Android:**
  - Implementar e iterar exactamente la misma lógica de "No superposición" para los gestos táctiles de arrastre.
