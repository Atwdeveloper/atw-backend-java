package in.anytimework.atwbackend.shared.security;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * Transparent AES-256-GCM encryption for a partner-PII String column - applied per field via
 * {@code @Convert(converter = PartnerEncryptedStringConverter.class)}, never {@code autoApply}. Identical
 * mechanism to {@link CompanyEncryptedStringConverter}, keyed separately (see {@link PiiEncryptionConfig}).
 *
 * <p>This class encrypts nothing on its own: each field must carry the {@code @Convert} explicitly
 * ({@code PartnerKyc.aadhaarNumber}/{@code panNumber}, {@code PartnerBankDetail.accountNumber}). A converter
 * that was built but never applied has already left data in plaintext three times in this project.</p>
 */
@Component
@Converter(autoApply = false)
public class PartnerEncryptedStringConverter implements AttributeConverter<String, String> {

    private final PiiEncryptor encryptor;

    public PartnerEncryptedStringConverter(@Qualifier("partnerPiiEncryptor") PiiEncryptor encryptor) {
        this.encryptor = encryptor;
    }

    @Override
    public String convertToDatabaseColumn(String attribute) {
        return encryptor.encrypt(attribute);
    }

    @Override
    public String convertToEntityAttribute(String dbData) {
        return encryptor.decrypt(dbData);
    }
}
