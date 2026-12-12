#!/usr/bin/env python3
"""Prueba el chat de la web con las preguntas de evals/chat-web.json y enseña cada respuesta junto a lo
que se espera, para revisarlas a ojo. Una conversación nueva por pregunta. Cuenta para la cuota diaria de la IP
(60 mensajes): son 60 preguntas, así que caben justas de una vez.

    python3 evals/run_web_chat_evals.py https://<URL del asistente desplegado>

Con números detrás, solo esas preguntas (las que fallaron la vez anterior, sin gastar la cuota en las demás):

    python3 evals/run_web_chat_evals.py https://<URL del asistente desplegado> 6 14 28 48

Antes de preguntar despierta al asistente, como hace la web al abrir el chat. Una pregunta sin respuesta (un 504 de
Cloud Run, sin conexión) no para las demás: se dice el código y se sigue. Acaba con error si alguna no tuvo respuesta
de la IA. PREGUNTAS: otro fichero de preguntas (para las pruebas del script).
"""
import json
import os
import pathlib
import sys
import urllib.error
import urllib.request
import uuid

PREGUNTAS = pathlib.Path(os.environ.get("PREGUNTAS")
                         or pathlib.Path(__file__).resolve().parent / "chat-web.json")


def despertar(base):
    """Como el widget: una petición de salud que arranca el asistente si estaba dormido. Si falla, se sigue."""
    try:
        with urllib.request.urlopen(base + "/actuator/health/readiness", timeout=30) as r:
            print(f"Asistente despierto ({r.status}).\n")
    except urllib.error.HTTPError as e:
        print(f"Al despertar al asistente: {e.code}. Se sigue.\n")
    except OSError as e:
        print(f"Al despertar al asistente: sin conexión ({type(e).__name__}). Se sigue.\n")


def preguntar(base, caso):
    """Devuelve (estado, tipo, respuesta). Lo que no es JSON (la página de un 504) no se enseña: solo que no lo es."""
    cuerpo = json.dumps({"conversacion": str(uuid.uuid4()), "mensaje": caso["pregunta"],
                         "historial": caso.get("historial", [])}).encode()
    peticion = urllib.request.Request(base + "/web/chat", data=cuerpo, method="POST", headers={
        "Content-Type": "application/json", "Origin": "https://pablocoviza.com"})
    try:
        with urllib.request.urlopen(peticion, timeout=30) as r:
            estado, crudo = r.status, r.read()
    except urllib.error.HTTPError as e:
        estado, crudo = e.code, e.read()
    except OSError as e:
        return None, f"sin conexión: {type(e).__name__}", None
    try:
        respuesta = json.loads(crudo or b"{}")
    except ValueError:
        return estado, "sin JSON", None
    if not isinstance(respuesta, dict):
        return estado, "sin JSON", None
    return estado, respuesta.get("tipo"), respuesta.get("respuesta")


def main(url, numeros):
    preguntas = json.loads(PREGUNTAS.read_text(encoding="utf-8"))
    fuera = [n for n in numeros if not 1 <= n <= len(preguntas)]
    if fuera:
        sys.exit(f"No hay pregunta {', '.join(map(str, fuera))}: la lista tiene {len(preguntas)}.")
    elegidas = numeros or list(range(1, len(preguntas) + 1))
    base = url.rstrip("/")
    despertar(base)
    sin_ia = []
    for n in elegidas:
        caso = preguntas[n - 1]
        estado, tipo, respuesta = preguntar(base, caso)
        if estado != 200 or tipo != "ia":
            sin_ia.append(n)
        marca = tipo if estado is None else f"{estado} {tipo}"
        print(f"{n}. {caso['pregunta']}\n   [{marca}] {respuesta}\n   Se espera: {caso['esperado']}\n")
    if sin_ia:
        sys.exit(f"{len(sin_ia)} de {len(elegidas)} sin respuesta de la IA: {', '.join(map(str, sin_ia))}")


if __name__ == "__main__":
    if len(sys.argv) < 2 or not all(a.isdigit() for a in sys.argv[2:]):
        sys.exit("Uso: run_web_chat_evals.py <URL del asistente> [números de pregunta...]")
    main(sys.argv[1], [int(a) for a in sys.argv[2:]])
