-- Match Core's mail, recipient and approval fields to the native address limit.
USE smartmail;
ALTER TABLE mail_message MODIFY COLUMN sender_email VARCHAR(190) NOT NULL,
    MODIFY COLUMN reply_to VARCHAR(190) NULL;
ALTER TABLE mail_recipient MODIFY COLUMN recipient_email VARCHAR(190) NOT NULL;
ALTER TABLE mailbox_item MODIFY COLUMN account_email VARCHAR(190) NULL;
ALTER TABLE agent_send_request MODIFY COLUMN mailbox_email VARCHAR(190) NOT NULL;
