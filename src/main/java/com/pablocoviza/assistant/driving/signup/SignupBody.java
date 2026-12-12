package com.pablocoviza.assistant.driving.signup;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Lo que manda la página de alta: la invitación (del fragmento de la URL) y, en el canje, lo que devuelve el SDK. En el
 * aviso de que la ventana de Meta se cerró, el paso (current_step) y el código de error (error_id) que dio Meta, si
 * los dio; nunca su texto.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record SignupBody(String invitacion, String code, String waba, String numero, String paso, Integer error) {
}
