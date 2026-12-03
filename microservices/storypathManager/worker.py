import json
import logging
import os
import sqlite3
import time

import pika
import history

QUEUE = os.getenv("CHOICE_QUEUE", "storypathmanager.player-choice")
EXCHANGE = "scenemanager.events"
ROUTE = "player-choice.made"


def receive(channel, delivery, _properties, body):
    try:
        history.record(history.parse_event(json.loads(body)))
    except (ValueError, OverflowError, RecursionError):
        logging.warning("Rejected invalid choice event", exc_info=True)
        channel.basic_reject(delivery.delivery_tag, requeue=False)
        return
    channel.basic_ack(delivery.delivery_tag)


def consume():
    connection = pika.BlockingConnection(pika.URLParameters(os.environ["AMQP_URL"]))
    try:
        channel = connection.channel()
        channel.exchange_declare(exchange=EXCHANGE, exchange_type="topic", durable=True)
        dead_queue = QUEUE + ".dead"
        channel.queue_declare(queue=dead_queue, durable=True)
        channel.queue_declare(queue=QUEUE, durable=True, arguments={
            "x-dead-letter-exchange": "", "x-dead-letter-routing-key": dead_queue})
        channel.queue_bind(queue=QUEUE, exchange=EXCHANGE, routing_key=ROUTE)
        channel.basic_qos(prefetch_count=1)
        channel.basic_consume(queue=QUEUE, on_message_callback=receive, auto_ack=False)
        channel.start_consuming()
    finally:
        if connection.is_open:
            connection.close()


if __name__ == "__main__":
    history.initialize()
    while True:
        try:
            consume()
        except (pika.exceptions.AMQPConnectionError, sqlite3.OperationalError, OSError):
            logging.exception("Consumer interrupted. Reconnecting in five seconds")
            time.sleep(5)
