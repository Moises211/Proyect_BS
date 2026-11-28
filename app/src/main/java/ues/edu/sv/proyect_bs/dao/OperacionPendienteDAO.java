package ues.edu.sv.proyect_bs.dao;

import androidx.room.*;
import java.util.List;
import ues.edu.sv.proyect_bs.modelos.OperacionPendiente;

@Dao
public interface OperacionPendienteDAO {
    @Insert
    long insertar(OperacionPendiente value);

    @Update
    void actualizar(OperacionPendiente value);

    @Delete
    void eliminar(OperacionPendiente value);

    @Query("SELECT * FROM operaciones_pendientes WHERE estado = 'PENDIENTE' ORDER BY creadoEn")
    List<OperacionPendiente> obtenerPendientes();

    @Query("SELECT * FROM operaciones_pendientes "
            + "WHERE estado = 'PENDIENTE' AND recurso = :recurso")
    List<OperacionPendiente> obtenerPendientesPorRecurso(String recurso);

    @Query("SELECT * FROM operaciones_pendientes WHERE recurso = :recurso "
            + "AND registroId = :registroId ORDER BY creadoEn")
    List<OperacionPendiente> obtenerPorRecursoYRegistro(String recurso, Long registroId);

    @Transaction
    default void guardarReemplazando(OperacionPendiente operation) {
        List<OperacionPendiente> existing = obtenerPorRecursoYRegistro(
                operation.recurso, operation.registroId);
        if (existing.isEmpty()) {
            insertar(operation);
            return;
        }
        OperacionPendiente current = existing.get(0);
        current.metodo = operation.metodo;
        current.payload = operation.payload;
        current.estado = operation.estado;
        current.creadoEn = operation.creadoEn;
        current.intentos = 0;
        actualizar(current);
        for (int index = 1; index < existing.size(); index++) {
            eliminarPorId(existing.get(index).id);
        }
    }

    @Query("DELETE FROM operaciones_pendientes WHERE recurso = :recurso "
            + "AND registroId = :registroId")
    void eliminarPorRecursoYRegistro(String recurso, Long registroId);

    @Query("DELETE FROM operaciones_pendientes WHERE id = :id")
    void eliminarPorId(long id);

    @Query("DELETE FROM operaciones_pendientes "
            + "WHERE recurso = :recurso AND metodo = :metodo "
            + "AND registroId = :registroId")
    void eliminarPorOperacion(String recurso, String metodo, Long registroId);
}
